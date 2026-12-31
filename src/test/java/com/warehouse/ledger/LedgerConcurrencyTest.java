package com.warehouse.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingDto;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerTotalsDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerHistoryRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerEntryMapper;
import com.warehouse.service.ledger.LedgerEntryService;
import com.warehouse.service.ledger.LedgerQueryService;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_SETTLEMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.ledger.LedgerRaces.attempt;
import static com.warehouse.ledger.LedgerRaces.meet;
import static com.warehouse.ledger.LedgerRaces.race;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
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
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private DayClosingService closingService;
    @Autowired
    private LedgerQueryService queryService;
    @SpyBean
    private LedgerEntryMapper mapper;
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

        assertThat(race(USER, () -> entryService.create(there.build()), () -> entryService.create(back.build())))
                .allSatisfy(outcome -> assertThat(outcome).isInstanceOf(LedgerEntryDto.class));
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
    void waitingEntrySeesTheRegisterMovedToAHiddenStoreMeanwhile() {
        grant(MANAGER, merkez, LedgerLevel.RECORD);

        Object outcome = LedgerRaces.whileHolding(transactionManager, () -> cashBalanceService.lock(kasa.getId()),
                this::onLockArrival,
                () -> LedgerRaces.attempt(MANAGER, "FINANCE", () -> entryService.create(cashOut().build())),
                () -> cashRegisterRepository.findById(kasa.getId()).orElseThrow().setBranch(sube));

        assertThat(outcome).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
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
        assertThat(historyRepository.findAll()).noneMatch(change -> change.getAction().equals("CANCEL"));
    }

    @Test
    void waitingEditSeesTheDayClosedMeanwhile() {
        grant(MANAGER, merkez, LedgerLevel.RECORD);
        login(MANAGER, "FINANCE");
        LedgerRequests request = cashOut();
        LedgerEntryDto created = entryService.create(request.build());
        login(USER, "ADMIN");

        Object outcome = whileHolding(() -> cashBalanceService.lock(kasa.getId()),
                () -> {
                    login(MANAGER, "FINANCE");
                    return entryService.update(created.id(),
                            request.amount("150").version(created.version()).build());
                },
                () -> close(kasa));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_DAY_LOCKED);
        assertThat(stored(created).getAmount()).isEqualByComparingTo("100");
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
        assertThat(historyRepository.findAll()).noneMatch(change -> change.getAction().equals("REOPEN"));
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

    /** Satırlar okunduktan sonra kaydedilen satış, aynı cevabın toplamında ve kasasında görünmez. */
    @Test
    void dayAnswerIsOneMomentEvenIfASaleIsSavedWhileReading() {
        AtomicBoolean saved = saleSavedAfterTheRowsAreRead();

        DayViewDto day = queryService.day(TODAY, merkez.getId());

        assertThat(saved).as("satış okuma sırasında kaydedilmeli").isTrue();
        assertThat(day.income()).isEmpty();
        assertThat(day.totals().sales()).as("satış toplamı").isEqualByComparingTo("0");
        assertThat(day.registers()).singleElement().satisfies(register ->
                assertThat(register.balance()).as("kasadaki nakit").isEqualByComparingTo("1000.00"));
    }

    @Test
    void entryListAnswerIsOneMomentEvenIfASaleIsSavedWhileReading() {
        AtomicBoolean saved = saleSavedAfterTheRowsAreRead();

        PagedResponse<LedgerEntryDto> answer =
                queryService.entries(LedgerFilters.all().branch(merkez.getId()).build(), 0, 20);

        assertThat(saved).as("satış okuma sırasında kaydedilmeli").isTrue();
        assertThat(answer.getContent()).isEmpty();
        assertThat(((LedgerTotalsDto) answer.getMetadata().get("totals")).sales())
                .as("satış toplamı").isEqualByComparingTo("0");
    }

    /** Satırlar toplamlardan önce okunup çevrilir; satış o sırada başka bir işlemde kaydedilir. */
    private AtomicBoolean saleSavedAfterTheRowsAreRead() {
        AtomicBoolean saved = new AtomicBoolean();
        LedgerRequests sale = LedgerRequests.of(SALE).method(CASH).register(kasa.getId()).amount("500");
        doAnswer(invocation -> {
            if (saved.compareAndSet(false, true)) {
                Object outcome = CompletableFuture
                        .supplyAsync(() -> attempt(USER, "ADMIN", () -> entryService.create(sale.build()))).join();
                assertThat(outcome).isInstanceOf(LedgerEntryDto.class);
            }
            return invocation.callRealMethod();
        }).when(mapper).toDtos(anyList());
        return saved;
    }

    /** Yazan, kasa kilidini istediği anda gelmiş sayılır. */
    private Object whileHolding(Runnable lock, Supplier<Object> writer, Runnable change) {
        return LedgerRaces.whileHolding(transactionManager, lock, this::onLockArrival,
                () -> attempt(USER, "ADMIN", writer), change);
    }

    private void onLockArrival(Runnable arrived) {
        doAnswer(invocation -> {
            arrived.run();
            return invocation.callRealMethod();
        }).when(cashBalanceService).lock(any(Long[].class));
    }

    /** Kilit her kasayı önce okur; bir iş parçacığının dördüncü okuması iki kilidin arasıdır. */
    private void meetBetweenTheTwoLocks() {
        CountDownLatch bothHoldingOne = new CountDownLatch(2);
        ThreadLocal<Integer> reads = ThreadLocal.withInitial(() -> 0);
        Answer<?> real = mockingDetails(registerSpy).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            reads.set(reads.get() + 1);
            if (reads.get() == 4) {
                meet(bothHoldingOne);
            }
            return real.answer(invocation);
        }).when(registerSpy).findById(any());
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
