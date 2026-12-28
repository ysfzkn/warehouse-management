package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.SettlementDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerHistoryRepository;
import com.warehouse.service.ledger.LedgerAccess;
import com.warehouse.service.ledger.LedgerEntryService;
import com.warehouse.service.ledger.SettlementService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_SETTLEMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Bir satışın parası iki ödemede birden sayılmamalı ve ödeme, kilidi beklerken değişen satışın
 * eski tutarına ya da eski mağazasına güvenmemeli. Yalnızca gerçek işlemler çakışınca görünür:
 * bu sınıf işlem açmaz ve yazdığını kendisi siler.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SettlementConcurrencyTest extends LedgerTestBase {

    private static final String ADMIN = "odeme-yoneticisi";
    private static final String MANAGER = "odeme-muduru";
    private static final Set<String> WRITERS = Set.of(ADMIN, MANAGER);
    /** Kilit varken ikinci iş parçacığı buluşmaya gelemez; birincisi bu kadar bekleyip devam eder. */
    private static final long RENDEZVOUS_MILLIS = 500;
    /** Bekleyen iş parçacığının kilide dayanması için tanınan süre. */
    private static final long BLOCKED_MILLIS = 300;

    @Autowired
    private SettlementService settlementService;
    @Autowired
    private LedgerEntryService entryService;
    @SpyBean
    private LedgerAccess access;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private LedgerHistoryRepository historyRepository;
    @Autowired
    private BankRepository bankRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private CashRegister subeKasa;
    private Bank bank;
    private LedgerRequests saleRequest;
    private LedgerEntryDto sale;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Ödeme mağazası");
        sube = branch("Ödeme şubesi");
        kasa = register(merkez, BigDecimal.ZERO);
        subeKasa = register(sube, BigDecimal.ZERO);
        bank = new Bank();
        bank.setName("Ödeme Bankası");
        bankRepository.save(bank);
        login(ADMIN, "ADMIN");
        saleRequest = cardSale();
        sale = entryService.create(saleRequest.build());
    }

    @AfterEach
    void removeWhatWasCommitted() {
        historyRepository.deleteAll(historyRepository.findAll().stream()
                .filter(change -> WRITERS.contains(change.getChangedBy()))
                .toList());
        List<LedgerEntry> entries = entries();
        // Satışlar ödeme satırına bağlı olabilir; önce onlar silinir.
        ledgerEntryRepository.deleteAll(entries.stream().filter(e -> e.getType() != BANK_SETTLEMENT).toList());
        ledgerEntryRepository.deleteAll(entries.stream().filter(e -> e.getType() == BANK_SETTLEMENT).toList());
        cashRegisterRepository.deleteAll(List.of(kasa, subeKasa));
        userRepository.findByUsername(MANAGER).ifPresent(user -> {
            branchGrantRepository.deleteAll(branchGrantRepository.findByUserId(user.getId()));
            userRepository.delete(user);
        });
        branchRepository.deleteAll(List.of(merkez, sube));
        bankRepository.delete(bank);
    }

    @Test
    void oneSaleCannotEnterTwoSettlements() {
        meetWhileWriting();

        List<Object> outcomes = race(() -> settle(SettlementRequests.of(sale)),
                () -> settle(SettlementRequests.of(sale)));

        assertThat(outcomes).filteredOn(SettlementDto.class::isInstance).hasSize(1);
        assertThat(outcomes).filteredOn(ErrorCode.class::isInstance)
                .containsExactly(ErrorCode.LEDGER_ALREADY_SETTLED);
        assertThat(settlements()).hasSize(1);
    }

    /** Hangisi kazanırsa kazansın, ödemenin brütü bağlı satışın tutarıdır. */
    @Test
    void saleCannotBeEditedWhileBeingSettled() {
        meetWhileWriting();

        List<Object> outcomes = race(() -> settle(SettlementRequests.of(sale).net("90")),
                () -> entryService.update(sale.id(),
                        saleRequest.amount("150").version(sale.version()).build()));

        BigDecimal amount = stored(sale).getAmount();
        if (outcomes.get(0) instanceof SettlementDto settled) {
            assertThat(outcomes.get(1)).isEqualTo(ErrorCode.LEDGER_ALREADY_SETTLED);
            assertThat(amount).isEqualByComparingTo("100");
            assertThat(settled.gross()).isEqualByComparingTo(amount);
        } else {
            assertThat(outcomes.get(0)).isEqualTo(ErrorCode.LEDGER_STALE);
            assertThat(amount).isEqualByComparingTo("150");
            assertThat(settlements()).isEmpty();
        }
    }

    @Test
    void waitingSettlementSeesTheAmountChangedMeanwhile() {
        Object outcome = whileHoldingTheSale(ADMIN, "ADMIN", () -> settle(SettlementRequests.of(sale).net("90")),
                () -> stored(sale).setAmount(new BigDecimal("150.00")));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_STALE);
        assertNothingIsLinked();
    }

    /** Beklerken görünmeyen mağazaya taşınan satış, artık bu kişinin satışı değildir. */
    @Test
    void waitingSettlementSeesTheSaleMovedToAnotherBranchMeanwhile() {
        grant(MANAGER, merkez, LedgerLevel.MANAGE);

        Object outcome = whileHoldingTheSale(MANAGER, "FINANCE", () -> settle(SettlementRequests.of(sale)),
                () -> stored(sale).setRegister(cashRegisterRepository.findById(subeKasa.getId()).orElseThrow()));

        assertThat(outcome).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertNothingIsLinked();
    }

    @Test
    void waitingUndoSeesTheRightLoweredMeanwhile() {
        SettlementDto settled = settle(SettlementRequests.of(sale));
        BranchGrant grant = grant(MANAGER, merkez, LedgerLevel.MANAGE);

        Object outcome = whileHoldingTheSale(MANAGER, "FINANCE", () -> undo(settled),
                () -> branchGrantRepository.findById(grant.getId()).orElseThrow().setLevel(LedgerLevel.VIEW));

        assertThat(outcome).isEqualTo(ErrorCode.UNAUTHORIZED_ACTION);
        assertThat(settlements()).singleElement()
                .satisfies(row -> assertThat(row.getCancelledAt()).isNull());
    }

    @Test
    void aSettlementIsUndoneOnce() {
        SettlementDto settled = settle(SettlementRequests.of(sale));
        meetWhileWriting();

        List<Object> outcomes = race(() -> undo(settled), () -> undo(settled));

        assertThat(outcomes).filteredOn(SettlementDto.class::isInstance).hasSize(1);
        assertThat(outcomes).filteredOn(ErrorCode.class::isInstance).containsExactly(ErrorCode.INVALID_VALUE);
        assertThat(historyRepository.findAll())
                .filteredOn(change -> change.getChangedBy().equals(ADMIN)).hasSize(1);
    }

    @Test
    void theSameRequestSentTwiceAtOnceCreatesOneSettlement() {
        meetWhileWriting();
        SettlementRequests request = SettlementRequests.of(sale);

        List<Object> outcomes = race(() -> settle(request), () -> settle(request));

        assertOneSettlementReturnedTwice(outcomes);
    }

    /** Ortak satış olmayınca sıraya sokan kilit de yoktur; çifti yalnızca tekil kısıt yakalar. */
    @Test
    void theSameRequestIdForDifferentSalesAtOnceCreatesOneSettlement() {
        LedgerEntryDto other = entryService.create(cardSale().build());
        UUID requestId = UUID.randomUUID();
        meetWhileWriting();

        List<Object> outcomes = race(() -> settle(SettlementRequests.of(sale).requestId(requestId)),
                () -> settle(SettlementRequests.of(other).requestId(requestId)));

        assertOneSettlementReturnedTwice(outcomes);
        assertThat(entries()).filteredOn(entry -> entry.getSettlement() != null).hasSize(1);
    }

    private void assertOneSettlementReturnedTwice(List<Object> outcomes) {
        assertThat(settlements()).hasSize(1);
        Long id = settlements().get(0).getId();
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome)
                .isInstanceOfSatisfying(SettlementDto.class, dto -> assertThat(dto.entry().id()).isEqualTo(id)));
    }

    private void assertNothingIsLinked() {
        assertThat(settlements()).isEmpty();
        assertThat(stored(sale).getSettlement()).isNull();
    }

    /** Yazmanın saati, bütün denetimlerden sonra okunur; iki taraf orada buluşturulur. */
    private void meetWhileWriting() {
        CountDownLatch bothChecked = new CountDownLatch(2);
        when(clock.now()).thenAnswer(invocation -> {
            await(bothChecked, RENDEZVOUS_MILLIS);
            return TODAY.atTime(12, 0);
        });
    }

    private List<Object> race(Supplier<Object> first, Supplier<Object> second) {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<CompletableFuture<Object>> calls = List.of(first, second).stream()
                    .map(call -> CompletableFuture.supplyAsync(() -> attempt(ADMIN, "ADMIN", call), pool))
                    .toList();
            return calls.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdown();
        }
    }

    /**
     * Bir işlem satışı kilitler, {@code writer} kilide dayanınca değişikliği yapıp bitirir. Yazan,
     * görünürlüğü sorarken satışı okur ve ardından kilide gelir.
     */
    private Object whileHoldingTheSale(String username, String role, Supplier<Object> writer, Runnable change) {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            return new TransactionTemplate(transactionManager).execute(status -> {
                entityManager.refresh(stored(sale), LockModeType.PESSIMISTIC_WRITE);
                CountDownLatch reading = new CountDownLatch(1);
                doAnswer(invocation -> {
                    reading.countDown();
                    return invocation.callRealMethod();
                }).when(access).visibleEntries();
                CompletableFuture<Object> waiting =
                        CompletableFuture.supplyAsync(() -> attempt(username, role, writer), pool);
                awaitQuietly(reading, TimeUnit.SECONDS.toMillis(5));
                awaitQuietly(new CountDownLatch(1), BLOCKED_MILLIS);
                assertThat(waiting).as("yazan kilidi beklemeli").isNotDone();
                change.run();
                return waiting;
            }).join();
        } finally {
            pool.shutdown();
        }
    }

    private static void await(CountDownLatch latch, long millis) {
        latch.countDown();
        awaitQuietly(latch, millis);
    }

    private static void awaitQuietly(CountDownLatch latch, long millis) {
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Sonuç ya dönen değerdir ya da reddin hata kodu. */
    private Object attempt(String username, String role, Supplier<Object> call) {
        login(username, role);
        try {
            return call.get();
        } catch (WarehouseManagementException e) {
            return e.getErrorCode();
        } finally {
            logout();
        }
    }

    private SettlementDto settle(SettlementRequests request) {
        return settlementService.settle(request.build());
    }

    private SettlementDto undo(SettlementDto settled) {
        return settlementService.cancel(settled.entry().id(),
                new CancelRequest("Yanlış", settled.entry().version()));
    }

    private LedgerRequests cardSale() {
        return LedgerRequests.of(SALE).register(kasa.getId()).method(CARD).bank(bank.getId());
    }

    private LedgerEntry stored(LedgerEntryDto entry) {
        return ledgerEntryRepository.findById(entry.id()).orElseThrow();
    }

    private List<LedgerEntry> settlements() {
        return entries().stream().filter(entry -> entry.getType() == BANK_SETTLEMENT).toList();
    }

    private List<LedgerEntry> entries() {
        return ledgerEntryRepository.findAll().stream()
                .filter(entry -> WRITERS.contains(entry.getCreatedBy()))
                .toList();
    }
}
