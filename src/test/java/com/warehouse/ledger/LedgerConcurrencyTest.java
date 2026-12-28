package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingDto;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerHistoryRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerEntryService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_SETTLEMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * Kilidi bekleyen yazma, beklemeden önce okuduğu kasaya ve kayda güvenemez: o sırada gün
 * kapanmış, kasa pasife alınmış ya da kayıt iptal edilmiş olabilir. Karşılıklı iki aktarım da
 * birbirini kilitleyememeli. Yalnızca gerçek işlemler çakışınca görünür: bu sınıf işlem
 * açmaz ve yazdığını kendisi siler.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LedgerConcurrencyTest extends LedgerTestBase {

    private static final String USER = "bekleyen-yonetici";
    private static final String MANAGER = "yetkisi-inen";
    private static final Set<String> WRITERS = Set.of(USER, MANAGER);
    private static final long RENDEZVOUS_MILLIS = 500;
    /** Bekleyen iş parçacığının kilide dayanması için tanınan süre. */
    private static final long BLOCKED_MILLIS = 300;

    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private DayClosingService closingService;
    @SpyBean
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private LedgerHistoryRepository historyRepository;
    @Autowired
    private DayClosingRepository dayClosingRepository;
    @Autowired
    private BankRepository bankRepository;
    @Autowired
    private EntityManager entityManager;
    @SpyBean
    private CashRegisterRepository registerSpy;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private Branch merkez;
    private CashRegister kasa;
    private CashRegister ikinciKasa;
    private Branch sube;
    private Bank bank;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Bekleme mağazası");
        kasa = register(merkez, new BigDecimal("1000.00"));
        sube = branch("Bekleme şubesi");
        ikinciKasa = register(sube, new BigDecimal("1000.00"));
        bank = new Bank();
        bank.setName("Bekleme Bankası");
        bankRepository.save(bank);
        login(USER, "ADMIN");
    }

    @AfterEach
    void removeWhatWasCommitted() {
        historyRepository.deleteAll(historyRepository.findAll().stream()
                .filter(change -> WRITERS.contains(change.getChangedBy()))
                .toList());
        List<LedgerEntry> entries = ledgerEntryRepository.findAll().stream()
                .filter(entry -> WRITERS.contains(entry.getCreatedBy()))
                .toList();
        // Satışlar ödeme satırına bağlı olabilir; önce onlar silinir.
        ledgerEntryRepository.deleteAll(entries.stream().filter(e -> e.getSettlement() != null).toList());
        ledgerEntryRepository.deleteAll(entries.stream().filter(e -> e.getSettlement() == null).toList());
        dayClosingRepository.deleteAll(dayClosingRepository.findAll().stream()
                .filter(closing -> WRITERS.contains(closing.getClosedBy()))
                .toList());
        cashRegisterRepository.deleteAll(List.of(kasa, ikinciKasa));
        userRepository.findByUsername(MANAGER).ifPresent(user ->
                branchGrantRepository.deleteAll(branchGrantRepository.findByUserId(user.getId())));
        branchRepository.deleteAll(List.of(merkez, sube));
        bankRepository.delete(bank);
        userRepository.findByUsername(MANAGER).ifPresent(userRepository::delete);
    }

    /**
     * İki aktarım da ilk kasayı kilitledikten sonra ikinciye geçmeden buluşturulur. Kilitler id
     * sırasıyla alınmasaydı her biri ötekinin kasasını beklerdi.
     */
    @Test
    void oppositeTransfersDoNotDeadlock() {
        meetBetweenTheTwoLocks();
        LedgerRequests there = LedgerRequests.of(REGISTER_TRANSFER).register(kasa.getId())
                .counter(ikinciKasa.getId());
        LedgerRequests back = LedgerRequests.of(REGISTER_TRANSFER).register(ikinciKasa.getId())
                .counter(kasa.getId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<CompletableFuture<Object>> calls = List.of(there, back).stream()
                    .map(request -> CompletableFuture.supplyAsync(
                            () -> attempt(() -> entryService.create(request.build())), pool))
                    .toList();
            assertThat(calls.stream().map(CompletableFuture::join).toList())
                    .allSatisfy(outcome -> assertThat(outcome).isInstanceOf(LedgerEntryDto.class));
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void waitingEntrySeesTheDayClosedMeanwhile() {
        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> entryService.create(cashOut().build()),
                () -> close(kasa));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_DAY_LOCKED);
        assertThat(entries()).isEmpty();
    }

    @Test
    void waitingEntrySeesTheRegisterDeactivatedMeanwhile() {
        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> entryService.create(cashOut().build()),
                () -> cashRegisterRepository.findById(kasa.getId()).orElseThrow().setActive(false));

        assertThat(outcome).isEqualTo(ErrorCode.INVALID_VALUE);
        assertThat(entries()).isEmpty();
        kasa = cashRegisterRepository.findById(kasa.getId()).orElseThrow();
    }

    @Test
    void waitingCancelSeesTheCancelCommittedMeanwhile() {
        LedgerEntryDto created = entryService.create(cashOut().build());

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> entryService.cancel(created.id(), new CancelRequest("İkinci", created.version())),
                () -> stored(created).setCancelledAt(TODAY.atTime(13, 0)));

        assertThat(outcome).isEqualTo(ErrorCode.INVALID_VALUE);
        assertThat(historyRepository.findAll()).noneMatch(change -> change.getChangedBy().equals(USER));
    }

    @Test
    void waitingEditSeesTheDayClosedMeanwhile() {
        LedgerRequests request = cashOut();
        LedgerEntryDto created = entryService.create(request.build());

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> entryService.update(created.id(),
                        request.amount("150").version(created.version()).build()),
                () -> close(kasa));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_DAY_LOCKED);
        assertThat(entries()).singleElement()
                .satisfies(entry -> assertThat(entry.getAmount()).isEqualByComparingTo("100"));
    }

    /** Kilitten önce okunan yetki satırı, beklerken düşürülen seviyeyi göstermez. */
    @Test
    void waitingCancelSeesTheRightLoweredMeanwhile() {
        LedgerEntryDto created = entryService.create(cashOut().build());
        BranchGrant grant = grant(MANAGER, merkez, LedgerLevel.MANAGE);

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> {
                    login(MANAGER, "FINANCE");
                    return entryService.cancel(created.id(), new CancelRequest("Yanlış", created.version()));
                },
                () -> lower(grant));

        assertThat(outcome).isEqualTo(ErrorCode.UNAUTHORIZED_ACTION);
    }

    /**
     * Eski günü kapatan beklerken daha yeni gün kapanmış olabilir; fark kaydı kilitli günün
     * bakiyesini değiştirirdi.
     */
    @Test
    void waitingCloseSeesTheLaterDayClosedMeanwhile() {
        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> closingService.close(new DayClosingRequest(kasa.getId(), TODAY.minusDays(1),
                        new BigDecimal("950"), new BigDecimal("1000"))),
                () -> close(kasa));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_DAY_LOCKED);
        assertThat(entries()).isEmpty();
        assertThat(dayClosingRepository.findAll())
                .filteredOn(closing -> closing.getClosedBy().equals(USER))
                .singleElement()
                .satisfies(closing -> assertThat(closing.getClosingDate()).isEqualTo(TODAY));
    }

    /** Gün yeniden kapandığı için tarih denetimi yetmez; eldeki eski satır hâlâ "açılmamış" görünür. */
    @Test
    void waitingReopenSeesTheDayReopenedAndClosedAgainMeanwhile() {
        DayClosingDto closed = closingService.close(new DayClosingRequest(kasa.getId(), TODAY,
                new BigDecimal("1000"), new BigDecimal("1000")));

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> closingService.reopen(closed.id(), new CancelRequest("İkinci", null)),
                () -> {
                    DayClosing first = dayClosingRepository.findById(closed.id()).orElseThrow();
                    first.setReopenedAt(TODAY.atTime(13, 0));
                    // Yenisinden önce yazılmalı: kasada günde tek geçerli kapanış olabilir.
                    dayClosingRepository.saveAndFlush(first);
                    close(kasa);
                });

        assertThat(outcome).isEqualTo(ErrorCode.INVALID_VALUE);
        assertThat(historyRepository.findAll()).noneMatch(change -> change.getChangedBy().equals(USER));
    }

    @Test
    void waitingCloseSeesTheRightLoweredMeanwhile() {
        BranchGrant grant = grant(MANAGER, merkez, LedgerLevel.MANAGE);

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> {
                    login(MANAGER, "FINANCE");
                    return closingService.close(new DayClosingRequest(kasa.getId(), TODAY,
                            new BigDecimal("950"), new BigDecimal("1000")));
                },
                () -> lower(grant));

        assertThat(outcome).isEqualTo(ErrorCode.UNAUTHORIZED_ACTION);
    }

    @Test
    void waitingReopenSeesTheRightLoweredMeanwhile() {
        DayClosingDto closed = closingService.close(new DayClosingRequest(kasa.getId(), TODAY,
                new BigDecimal("1000"), new BigDecimal("1000")));
        BranchGrant grant = grant(MANAGER, merkez, LedgerLevel.MANAGE);

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> {
                    login(MANAGER, "FINANCE");
                    return closingService.reopen(closed.id(), new CancelRequest("Yanlış", null));
                },
                () -> lower(grant));

        assertThat(outcome).isEqualTo(ErrorCode.UNAUTHORIZED_ACTION);
    }

    /** Beklerken başka kasaya taşınan kaydın yeni kasası kilitli değildir. */
    @Test
    void waitingCancelRejectsAnEntryMovedToAnotherRegister() {
        LedgerEntryDto created = entryService.create(cashOut().build());

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> entryService.cancel(created.id(), new CancelRequest("Yanlış", created.version())),
                () -> stored(created).setRegister(
                        cashRegisterRepository.findById(ikinciKasa.getId()).orElseThrow()));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_STALE);
    }

    /** Banka ödemesi kasayı değil satış satırını kilitler; iptal o satırı da beklemeli. */
    @Test
    void waitingCancelSeesTheSaleSettledMeanwhile() {
        LedgerEntryDto sale = entryService.create(LedgerRequests.of(SALE).register(kasa.getId())
                .method(CARD).bank(bank.getId()).build());

        Object outcome = whileHolding(
                () -> entityManager.refresh(stored(sale), LockModeType.PESSIMISTIC_WRITE),
                () -> entryService.cancel(sale.id(), new CancelRequest("Yanlış", sale.version())),
                () -> stored(sale).setSettlement(settlement()));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_ALREADY_SETTLED);
    }

    /**
     * Bir işlem kilidi alır, {@code writer} kilide dayanınca değişikliği yapıp bitirir.
     * Dönen değer yazanın sonucudur.
     */
    private Object whileHolding(Runnable lock, Supplier<Object> writer, Runnable change) {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            return new TransactionTemplate(transactionManager).execute(status -> {
                lock.run();
                CountDownLatch reachedTheLock = new CountDownLatch(1);
                doAnswer(invocation -> {
                    reachedTheLock.countDown();
                    return invocation.callRealMethod();
                }).when(cashBalanceService).lock(any(Long[].class));
                CompletableFuture<Object> waiting =
                        CompletableFuture.supplyAsync(() -> attempt(writer), pool);
                await(reachedTheLock, TimeUnit.SECONDS.toMillis(5));
                pause();
                assertThat(waiting).as("yazan kilidi beklemeli").isNotDone();
                change.run();
                return waiting;
            }).join();
        } finally {
            pool.shutdown();
        }
    }

    /** Kilit her kasayı önce okur; bir iş parçacığının dördüncü okuması iki kilidin arasıdır. */
    private void meetBetweenTheTwoLocks() {
        CountDownLatch bothHoldingOne = new CountDownLatch(2);
        ThreadLocal<Integer> reads = ThreadLocal.withInitial(() -> 0);
        Answer<?> real = mockingDetails(registerSpy).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            reads.set(reads.get() + 1);
            if (reads.get() == 4) {
                await(bothHoldingOne, RENDEZVOUS_MILLIS);
            }
            return real.answer(invocation);
        }).when(registerSpy).findById(any());
    }

    private static void await(CountDownLatch latch, long millis) {
        latch.countDown();
        try {
            latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void pause() {
        await(new CountDownLatch(2), BLOCKED_MILLIS);
    }

    /** Sonuç ya dönen değerdir ya da reddin hata kodu. */
    private Object attempt(Supplier<Object> call) {
        login(USER, "ADMIN");
        try {
            return call.get();
        } catch (WarehouseManagementException e) {
            return e.getErrorCode();
        } finally {
            logout();
        }
    }

    private void lower(BranchGrant grant) {
        branchGrantRepository.findById(grant.getId()).orElseThrow().setLevel(LedgerLevel.VIEW);
    }

    private LedgerRequests cashOut() {
        return LedgerRequests.of(CASH_OUT).register(kasa.getId()).description("Patron aldı");
    }

    private LedgerEntry stored(LedgerEntryDto entry) {
        return ledgerEntryRepository.findById(entry.id()).orElseThrow();
    }

    private LedgerEntry settlement() {
        LedgerEntry settlement = new LedgerEntry();
        settlement.setType(BANK_SETTLEMENT);
        settlement.setEntryDate(TODAY);
        settlement.setAmount(new BigDecimal("100.00"));
        settlement.setBank(bank);
        settlement.setCreatedBy(USER);
        settlement.setCreatedAt(TODAY.atTime(13, 0));
        return ledgerEntryRepository.save(settlement);
    }

    private void close(CashRegister register) {
        DayClosing closing = new DayClosing();
        closing.setRegister(register);
        closing.setClosingDate(TODAY);
        closing.setExpected(BigDecimal.ZERO);
        closing.setCounted(BigDecimal.ZERO);
        closing.setClosedBy(USER);
        closing.setClosedAt(TODAY.atTime(20, 0));
        dayClosingRepository.save(closing);
    }

    private List<LedgerEntry> entries() {
        return ledgerEntryRepository.findAll().stream()
                .filter(entry -> entry.getCreatedBy().equals(USER))
                .toList();
    }
}
