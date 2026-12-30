package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.CheckRequest;
import com.warehouse.dto.ledger.CheckResultDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.RescheduleRequest;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.entity.ledger.LedgerInstalment;
import com.warehouse.exception.ErrorCode;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerHistoryRepository;
import com.warehouse.repository.ledger.LedgerInstalmentRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.EntryCheckService;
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

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

import static com.warehouse.ledger.LedgerRaces.attempt;
import static com.warehouse.ledger.LedgerRaces.meet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Aynı plana iki kasadan aynı anda alınan para kalanı aşmamalı. Kasalar farklı olduğu için kasa
 * kilidi ikisini sıraya sokmaz; bunu yalnızca plan satırının kilidi yapar.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class InstalmentConcurrencyTest extends InstalmentTestBase {

    private static final String USER = "taksit-yoneticisi";

    @Autowired
    private EntryCheckService checkService;
    @SpyBean
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerEntryRepository entryRepository;
    @Autowired
    private LedgerInstalmentRepository instalmentRepository;
    @Autowired
    private LedgerHistoryRepository historyRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private LedgerEntryDto plan;

    @BeforeEach
    void createPlan() {
        login(USER, "ADMIN");
        plan = create(plannedSale("1000").due(FIRST_DUE, "1000"));
    }

    @AfterEach
    void removeWhatWasCommitted() {
        historyRepository.deleteAll(historyRepository.findAll().stream()
                .filter(change -> change.getChangedBy().equals(USER)).toList());
        instalmentRepository.deleteAll(instalmentRepository.findByPlanIdOrderBySeq(plan.id()));
        entries().forEach(entryRepository::delete);
        cashRegisterRepository.deleteAll(List.of(kasa, subeKasa));
        branchRepository.deleteAll(List.of(merkez, sube));
        bankRepository.delete(bank);
    }

    @Test
    void twoRegistersCannotCollectMoreThanTheRest() {
        CountDownLatch bothInserted = new CountDownLatch(2);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            meet(bothInserted);
            return null;
        }).when(cashBalanceService).assertNeverNegative(any(), any());

        List<Object> outcomes = LedgerRaces.race(USER,
                () -> entryService.create(collection(plan, "700").build()),
                () -> entryService.create(collection(plan, "700").register(subeKasa.getId()).build()));

        assertThat(outcomes).filteredOn(LedgerEntryDto.class::isInstance).hasSize(1);
        assertThat(outcomes).filteredOn(ErrorCode.class::isInstance).containsExactly(ErrorCode.INVALID_VALUE);
    }

    @Test
    void aWaitingCollectionSeesThePlanCancelledMeanwhile() {
        Object outcome = whileHoldingThePlan(() -> entryService.create(collection(plan, "10").build()),
                () -> stored().setCancelledAt(TODAY.atTime(13, 0)));

        assertThat(outcome).isEqualTo(ErrorCode.INVALID_VALUE);
        assertThat(entries()).hasSize(1);
    }

    /** Tahsilatın düzeltilmesi de planı bekler; yoksa iki düzeltme birlikte kalanı aşardı. */
    @Test
    void aWaitingEditOfACollectionSeesTheRestCollectedMeanwhile() {
        LedgerRequests request = collection(plan, "100");
        LedgerEntryDto collected = create(request);

        Object outcome = whileHoldingThePlan(() -> entryService.update(collected.id(),
                        request.amount("1000").version(collected.version()).build()),
                () -> collectInTheOtherRegister("900"));

        assertThat(outcome).isEqualTo(ErrorCode.INVALID_VALUE);
    }

    @Test
    void aWaitingCancelOfThePlanSeesTheCollectionMadeMeanwhile() {
        Object outcome = whileHoldingThePlan(
                () -> entryService.cancel(plan.id(), new CancelRequest("Yanlış", plan.version())),
                () -> collectInTheOtherRegister("100"));

        assertThat(outcome).isEqualTo(ErrorCode.LEDGER_STALE);
        assertThat(entries()).noneMatch(entry -> entry.getCancelledAt() != null);
    }

    @Test
    void aWaitingCheckSkipsWhatWasEditedMeanwhile() {
        CheckRequest request = new CheckRequest(true, List.of(new CheckRequest.Line(plan.id(), plan.version())));

        Object outcome = LedgerRaces.whileHolding(transactionManager, this::lockPlan, Runnable::run,
                () -> attempt(USER, "ADMIN", () -> checkService.check(request)),
                () -> stored().setDescription("Düzeltildi"));

        assertThat(((CheckResultDto) outcome).skipped()).containsExactly(plan.id());
    }

    /** Vade değişikliği kasaya dokunmaz; bekletecek tek kilit planınkidir. Tahsilat sürümü artırmaz. */
    @Test
    void aWaitingRescheduleSeesTheInstalmentPaidMeanwhile() {
        RescheduleRequest request = new RescheduleRequest(plan.version(),
                List.of(due(FIRST_DUE.plusMonths(1), "1000")));

        Object outcome = LedgerRaces.whileHolding(transactionManager, this::lockPlan, Runnable::run,
                () -> attempt(USER, "ADMIN", () -> instalmentService.reschedule(plan.id(), request)),
                () -> collectInTheOtherRegister("1000"));

        assertThat(outcome).isEqualTo(ErrorCode.INVALID_VALUE);
        assertThat(instalmentRepository.findByPlanIdOrderBySeq(plan.id())).singleElement()
                .extracting(LedgerInstalment::getDueDate).isEqualTo(FIRST_DUE);
    }

    private Object whileHoldingThePlan(Supplier<Object> writer, Runnable change) {
        return LedgerRaces.whileHolding(transactionManager, this::lockPlan,
                arrived -> doAnswer(invocation -> {
                    arrived.run();
                    return invocation.callRealMethod();
                }).when(cashBalanceService).lock(any(Long[].class)),
                () -> attempt(USER, "ADMIN", writer), change);
    }

    private void lockPlan() {
        entityManager.refresh(stored(), LockModeType.PESSIMISTIC_WRITE);
    }

    /** Servis kasa kilidinden geçerdi; burada satır doğrudan yazılır. */
    private void collectInTheOtherRegister(String amount) {
        LedgerEntry entry = new LedgerEntry();
        entry.setType(com.warehouse.enums.ledger.LedgerEntryType.INSTALMENT_COLLECTION);
        entry.setMethod(com.warehouse.enums.ledger.LedgerPaymentMethod.CASH);
        entry.setEntryDate(TODAY);
        entry.setAmount(new BigDecimal(amount));
        entry.setRegister(subeKasa);
        entry.setPlan(stored());
        entry.setCreatedBy(USER);
        entry.setCreatedAt(TODAY.atTime(13, 0));
        entryRepository.saveAndFlush(entry);
    }

    private LedgerEntry stored() {
        return entryRepository.findById(plan.id()).orElseThrow();
    }

    /** Tahsilatlar başta; plana bağlı oldukları için önce silinirler. */
    private List<LedgerEntry> entries() {
        return entryRepository.findAll().stream().filter(entry -> entry.getCreatedBy().equals(USER))
                .sorted(Comparator.comparing(LedgerEntry::getId).reversed()).toList();
    }
}
