package com.warehouse.ledger;

import com.warehouse.dto.ledger.CheckRequest;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.InstalmentRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.dto.ledger.PlanDetailDto;
import com.warehouse.dto.ledger.PlanDetailDto.InstalmentDto;
import com.warehouse.dto.ledger.PlanDetailDto.State;
import com.warehouse.dto.ledger.RescheduleRequest;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.EntryCheckService;
import com.warehouse.service.ledger.LedgerQueryService;
import com.warehouse.service.ledger.SettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.INSTALMENT;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.TRANSFER;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.LEDGER_ALREADY_SETTLED;
import static com.warehouse.exception.ErrorCode.LEDGER_STALE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Taksitli satışın parası iki kez sayılmamalı, müşteriden borcundan fazlası alınmamalı ve ödenmiş
 * taksit sonradan değişmemeli.
 */
class InstalmentServiceTest extends InstalmentTestBase {

    @Autowired
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerQueryService queryService;
    @Autowired
    private CashBalanceService cashBalance;
    @Autowired
    private SettlementService settlementService;
    @Autowired
    private EntryCheckService checkService;

    // --- Satış ve tahsilat ---

    @Test
    void theWholeSaleCountsOnItsDayAndOnlyTheDownPaymentEntersTheRegister() {
        LedgerEntryDto sale = create(saleWithDownPayment());

        DayViewDto day = queryService.day(TODAY, null);
        assertThat(day.totals().sales()).isEqualTo(money("12000"));
        assertThat(day.totals().instalmentSales()).isEqualTo(money("12000"));
        assertThat(day.totals().collections()).isEqualTo(money("2000"));
        assertThat(day.totals().cashCollections()).isEqualTo(money("2000"));
        assertThat(day.income()).extracting(LedgerEntryDto::id).containsExactly(sale.id());
        assertThat(day.collections()).singleElement().satisfies(down -> {
            assertThat(down.planId()).isEqualTo(sale.id());
            assertThat(down.customerName()).isEqualTo("Ayşe Yılmaz");
        });
        assertThat(day.transfers()).isEmpty();
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("3000");
        assertThat(detail(sale).row().remaining()).isEqualTo(money("10000"));
        assertThat(detail(sale).row().instalmentCount()).isEqualTo(5);
    }

    @Test
    void aCollectionFillsTheOldestInstalmentsFirst() {
        LedgerEntryDto sale = create(saleWithDownPayment());

        create(collection(sale, "3000"));

        assertThat(detail(sale).instalments()).extracting(InstalmentDto::paid).containsExactly(
                money("2000"), money("2000"), money("1000"), money("0"), money("0"), money("0"));
        assertThat(detail(sale).instalments()).extracting(InstalmentDto::state).containsExactly(
                State.PAID, State.PAID, State.PARTIAL, State.WAITING, State.WAITING, State.WAITING);
        assertThat(detail(sale).row()).satisfies(row -> {
            assertThat(row.paidCount()).isEqualTo(1);
            assertThat(row.nextDueDate()).isEqualTo(FIRST_DUE.plusMonths(1));
            assertThat(row.nextDueAmount()).isEqualTo(money("1000"));
        });
        assertRejected(() -> create(collection(sale, "10000")), INVALID_VALUE);
        create(collection(sale, "7000"));
        assertThat(detail(sale).row().remaining()).isEqualTo(money("0"));
        assertThat(detail(sale).collectable()).isFalse();
    }

    @Test
    void theOverpaymentMessageSaysWhatIsLeft() {
        LedgerEntryDto sale = create(saleWithDownPayment());

        assertThatThrownBy(() -> create(collection(sale, "10000.01")))
                .hasMessageContaining("10.000,00 TL");
    }

    @Test
    void editingACollectionCannotExceedTheRestButMayReuseItsOwnAmount() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        LedgerRequests request = collection(sale, "9000");
        LedgerEntryDto collected = create(request);

        assertRejected(() -> entryService.update(collected.id(),
                request.amount("10000.01").version(collected.version()).build()), INVALID_VALUE);
        LedgerEntryDto raised = entryService.update(collected.id(),
                request.amount("10000").version(collected.version()).build());

        assertThat(raised.amount()).isEqualTo(money("10000"));
    }

    @Test
    void aCollectionCannotPrecedeItsPlan() {
        LedgerEntryDto sale = create(saleWithDownPayment());

        assertRejected(() -> create(collection(sale, "1").on(TODAY.minusDays(1))), INVALID_VALUE);
    }

    /** Kartla tahsilat da kart satışı gibi bankada bekler; hesaba geçince değiştirilemez. */
    @Test
    void aCardCollectionWaitsInTheBankAndIsSettled() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        LedgerEntryDto card = create(collection(sale, "2000").method(CARD).bank(bank.getId()).commission("40"));

        assertThat(settlementService.pending()).singleElement().satisfies(pending -> {
            assertThat(pending.total()).isEqualTo(money("2000"));
            assertThat(pending.expectedNet()).isEqualTo(money("1960"));
        });
        settlementService.settle(SettlementRequests.of(card).net("1960").build());

        assertThat(settlementService.pending()).isEmpty();
        assertThat(queryService.day(TODAY, null).totals().expenses()).isEqualTo(money("40"));
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("3000");
        assertRejected(() -> cancel(card), LEDGER_ALREADY_SETTLED);
    }

    @Test
    void sendingTheSaleTwiceWritesOneDownPayment() {
        LedgerRequests request = saleWithDownPayment().requestId(UUID.randomUUID());

        LedgerEntryDto first = create(request);
        LedgerEntryDto second = create(request);

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(detail(first).collections()).hasSize(1);
        assertThat(detail(first).instalments()).hasSize(6);
    }

    // --- Planın biçimi ---

    @Test
    void aPlanMustAddUpAndRunForward() {
        assertRejected(() -> create(plannedSale("100").due(FIRST_DUE, "99.99")), INVALID_VALUE);
        assertRejected(() -> create(plannedSale("100").due(FIRST_DUE, "50").due(FIRST_DUE, "50")), INVALID_VALUE);
        assertRejected(() -> create(plannedSale("100").due(TODAY.minusDays(1), "100")), INVALID_VALUE);
        assertRejected(() -> create(plannedSale("100").down("50", CASH, null).due(TODAY, "50")), INVALID_VALUE);
        assertRejected(() -> create(plannedSale("100").down("100", CASH, null).due(FIRST_DUE, "1")), INVALID_VALUE);
        assertRejected(() -> create(plannedSale("100")), REQUIRED_FIELD_MISSING);
        assertRejected(() -> create(plannedSale("100").customer(" ", null).due(FIRST_DUE, "100")),
                REQUIRED_FIELD_MISSING);
        LedgerRequests tooLong = plannedSale("61");
        for (int day = 0; day < 61; day++) {
            tooLong.due(FIRST_DUE.plusDays(day), "1");
        }
        assertRejected(() -> create(tooLong), INVALID_VALUE);

        assertThat(create(plannedSale("100").due(TODAY, "100")).planId()).isNotNull();
    }

    @Test
    void planFieldsBelongOnlyToPlans() {
        LedgerRequests cash = LedgerRequests.of(SALE).method(CASH).register(kasa.getId());
        LedgerEntryDto plan = create(saleWithDownPayment());

        assertRejected(() -> create(cash.due(FIRST_DUE, "100")), INVALID_VALUE);
        assertRejected(() -> create(cash.noPlanFields().plan(plan.id())), INVALID_VALUE);
        assertRejected(() -> create(opening("100").down("10", CASH, null).due(FIRST_DUE, "90")), INVALID_VALUE);
        assertRejected(() -> create(collection(plan, "1").method(INSTALMENT)), INVALID_VALUE);
        assertRejected(() -> create(collection(plan, "1").customer("Ayşe", null)), INVALID_VALUE);
    }

    // --- Düzeltme ve iptal ---

    @Test
    void theAmountAndMethodOfAnInstalmentSaleAreFixed() {
        LedgerRequests request = saleWithDownPayment();
        LedgerEntryDto sale = create(request);
        LedgerRequests cash = LedgerRequests.of(SALE).method(CASH).register(kasa.getId());
        LedgerEntryDto cashSale = create(cash);
        request.noPlanFields().version(sale.version());

        assertRejected(() -> entryService.update(sale.id(), request.amount("12001").build()), INVALID_VALUE);
        request.amount("12000");
        assertRejected(() -> entryService.update(sale.id(), request.method(CASH).build()), INVALID_VALUE);
        assertRejected(() -> entryService.update(cashSale.id(), cash.method(INSTALMENT)
                .customer("Ayşe", null).version(cashSale.version()).build()), INVALID_VALUE);
    }

    /** Tahsilatın müşterisi planındadır; ad düzeltilince orada da değişir. */
    @Test
    void theCustomerOfASaleIsCorrectedOnItsCollectionsToo() {
        LedgerRequests request = saleWithDownPayment();
        LedgerEntryDto sale = create(request);

        entryService.update(sale.id(), request.noPlanFields().customer("Ayşe  Demir", null)
                .version(sale.version()).build());

        assertThat(detail(sale).row().customerName()).isEqualTo("Ayşe Demir");
        assertThat(detail(sale).collections()).extracting(LedgerEntryDto::customerName)
                .containsExactly("Ayşe Demir");
    }

    @Test
    void theDateOfAPlanStaysBeforeItsFirstCollectionAndDue() {
        LedgerRequests request = plannedSale("100").on(TODAY.minusDays(5)).due(TODAY.minusDays(2), "100");
        LedgerEntryDto sale = create(request);
        request.noPlanFields();
        create(collection(sale, "10").on(TODAY.minusDays(3)));

        assertRejected(() -> entryService.update(sale.id(),
                request.on(TODAY.minusDays(2)).version(sale.version()).build()), INVALID_VALUE);
        LedgerEntryDto moved = entryService.update(sale.id(),
                request.on(TODAY.minusDays(3)).version(sale.version()).build());
        assertThat(moved.date()).isEqualTo(TODAY.minusDays(3));

        LedgerRequests free = plannedSale("100").on(TODAY.minusDays(5)).due(TODAY.minusDays(2), "100");
        LedgerEntryDto uncollected = create(free);
        assertRejected(() -> entryService.update(uncollected.id(), free.noPlanFields().on(TODAY.minusDays(1))
                .version(uncollected.version()).build()), INVALID_VALUE);
    }

    @Test
    void theDownPaymentRowFollowsTheDateOfTheSale() {
        LedgerRequests request = saleWithDownPayment();
        LedgerEntryDto sale = create(request);

        entryService.update(sale.id(), request.noPlanFields().on(TODAY.minusDays(3)).version(sale.version()).build());

        assertThat(detail(sale).instalments().get(0).dueDate()).isEqualTo(TODAY.minusDays(3));
    }

    @Test
    void cancellingTheSaleCancelsItsDownPayment() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        LedgerEntryDto down = detail(sale).collections().get(0);

        cancel(sale);

        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1000");
        assertThat(entryService.history(down.id())).singleElement()
                .extracting(LedgerHistoryDto::reason).isEqualTo("Yanlış");
        assertRejected(() -> detail(sale), RESOURCE_NOT_FOUND);
        assertRejected(() -> create(collection(sale, "1")), INVALID_VALUE);
    }

    @Test
    void aPlanWithACollectionIsCancelledOnlyAfterIt() {
        LedgerEntryDto sale = create(plannedSale("100").due(FIRST_DUE, "100"));
        LedgerEntryDto collected = createLater(collection(sale, "10"));

        assertRejected(() -> cancel(sale), INVALID_VALUE);
        cancel(collected);

        assertThat(cancel(sale).cancelledAt()).isNotNull();
    }

    @Test
    void aSettledDownPaymentKeepsTheSale() {
        LedgerEntryDto sale = create(plannedSale("100").down("40", CARD, bank.getId()).due(FIRST_DUE, "60"));
        settlementService.settle(SettlementRequests.of(detail(sale).collections().get(0)).build());

        assertThatThrownBy(() -> cancel(sale)).hasMessageContaining("peşinatı");
        assertRejected(() -> cancel(sale), LEDGER_ALREADY_SETTLED);
    }

    /** Peşinat sonradan başka kasaya alınmış olabilir; oradaki kapalı günün sayımı korunur. */
    @Test
    void cancellingTheSaleRecalculatesTheClosedRegisterOfItsDownPayment() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        LedgerEntryDto down = detail(sale).collections().get(0);
        entryService.update(down.id(), collection(sale, "2000").plan(null).register(subeKasa.getId())
                .version(down.version()).build());
        BigDecimal counted = cashBalanceService.balance(subeKasa.getId(), TODAY);
        close(subeKasa, counted.toPlainString());

        cancel(sale);

        assertThat(cashBalanceService.balance(subeKasa.getId(), TODAY)).isEqualByComparingTo(counted);
    }

    // --- Vade değişikliği ---

    @Test
    void unpaidInstalmentsAreRescheduledEvenOnAClosedDay() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        create(collection(sale, "3000"));
        close(kasa, "6000");
        Long version = detail(sale).entry().version();
        List<InstalmentRequest> rows = List.of(due(FIRST_DUE, "2000"), due(FIRST_DUE.plusMonths(2), "1000"),
                due(FIRST_DUE.plusMonths(3), "7000"));

        PlanDetailDto after = instalmentService.reschedule(sale.id(), new RescheduleRequest(version, rows));

        assertThat(after.instalments()).extracting(InstalmentDto::seq).containsExactly(0, 1, 2, 3);
        assertThat(after.instalments().get(2).state()).isEqualTo(State.PAID);
        assertThat(after.row().remaining()).isEqualTo(money("7000"));
        assertThat(after.entry().version()).isEqualTo(version + 1);
        assertThat(entryService.history(sale.id())).singleElement().satisfies(change -> {
            assertThat(change.action()).isEqualTo("UPDATE");
            assertThat(change.before().at("/instalments")).hasSize(5);
            assertThat(change.after().at("/instalments/2/dueDate").asText()).isEqualTo("2027-04-28");
        });
        assertRejected(() -> instalmentService.reschedule(sale.id(), new RescheduleRequest(version, rows)),
                LEDGER_STALE);
    }

    @Test
    void whatIsPaidStaysAsItWas() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        create(collection(sale, "3000"));

        assertRescheduleRejected(sale, due(FIRST_DUE.plusDays(1), "2000"), due(FIRST_DUE.plusMonths(1), "8000"));
        assertRescheduleRejected(sale, due(FIRST_DUE, "3000"), due(FIRST_DUE.plusMonths(1), "7000"));
        assertRescheduleRejected(sale, due(FIRST_DUE, "2000"), due(FIRST_DUE.plusMonths(1), "999.99"),
                due(FIRST_DUE.plusMonths(2), "7000.01"));
        assertRescheduleRejected(sale, due(FIRST_DUE, "2000"), due(FIRST_DUE.plusMonths(1), "8001"));
        assertRescheduleRejected(sale, due(FIRST_DUE, "10000"));
    }

    @Test
    void addingInstalmentsAndSendingTheSamePlanWork() {
        LedgerEntryDto sale = create(plannedSale("100").due(FIRST_DUE, "100"));

        PlanDetailDto same = instalmentService.reschedule(sale.id(),
                new RescheduleRequest(sale.version(), List.of(due(FIRST_DUE, "100"))));
        assertThat(same.entry().version()).isEqualTo(sale.version());
        assertThat(entryService.history(sale.id())).isEmpty();

        PlanDetailDto split = instalmentService.reschedule(sale.id(), new RescheduleRequest(sale.version(),
                List.of(due(FIRST_DUE, "30"), due(FIRST_DUE.plusDays(1), "70"))));
        assertThat(split.instalments()).extracting(InstalmentDto::amount).containsExactly(money("30"), money("70"));
    }

    @Test
    void reschedulingClearsTheCheckMarkAndSendingTheSamePlanKeepsIt() {
        LedgerEntryDto sale = create(plannedSale("100").due(FIRST_DUE, "100"));
        checkService.check(new CheckRequest(true, List.of(new CheckRequest.Line(sale.id(), sale.version()))));

        LedgerEntryDto same = instalmentService.reschedule(sale.id(),
                new RescheduleRequest(sale.version(), List.of(due(FIRST_DUE, "100")))).entry();
        assertThat(same.checkedBy()).isEqualTo("admin");

        LedgerEntryDto moved = instalmentService.reschedule(sale.id(),
                new RescheduleRequest(sale.version(), List.of(due(FIRST_DUE.plusMonths(5), "100")))).entry();
        assertThat(moved.checkedAt()).isNull();
        assertThat(moved.checkedBy()).isNull();
        assertThat(moved.version()).isEqualTo(sale.version() + 1);
    }

    /** Eksik peşinat satış gününden beri gecikmiş görünür; vade değişikliği onu taksitlere taşır. */
    @Test
    void theMissingPartOfALoweredDownPaymentMovesToTheInstalments() {
        LedgerEntryDto sale = create(plannedSale("12000").down("2000", CASH, null).due(FIRST_DUE, "10000"));
        LedgerEntryDto down = detail(sale).collections().get(0);
        entryService.update(down.id(), collection(sale, "1500").plan(null).version(down.version()).build());
        when(clock.today()).thenReturn(TODAY.plusDays(1));
        assertThat(detail(sale).row().overdueAmount()).isEqualTo(money("500"));

        assertRescheduleRejected(sale, due(FIRST_DUE, "10000"));
        assertRescheduleRejected(sale, due(TODAY, "10500"));
        PlanDetailDto after = instalmentService.reschedule(sale.id(),
                new RescheduleRequest(sale.version(), List.of(due(FIRST_DUE, "10500"))));

        assertThat(after.instalments()).extracting(InstalmentDto::seq).containsExactly(0, 1);
        assertThat(after.instalments()).extracting(InstalmentDto::amount)
                .containsExactly(money("1500"), money("10500"));
        assertThat(after.row().overdueAmount()).isEqualTo(money("0"));
        assertThat(after.row().nextDueDate()).isEqualTo(FIRST_DUE);
        assertThat(entryService.history(sale.id())).singleElement().satisfies(change -> {
            assertThat(change.before().at("/downPayment").decimalValue()).isEqualByComparingTo("2000");
            assertThat(change.after().at("/downPayment").decimalValue()).isEqualByComparingTo("1500");
        });
    }

    @Test
    void aCancelledDownPaymentLeavesThePlan() {
        LedgerEntryDto sale = create(plannedSale("100").down("40", CASH, null).due(FIRST_DUE, "60"));
        cancel(detail(sale).collections().get(0));

        PlanDetailDto after = instalmentService.reschedule(sale.id(),
                new RescheduleRequest(sale.version(), List.of(due(TODAY, "40"), due(FIRST_DUE, "60"))));

        assertThat(after.instalments()).extracting(InstalmentDto::seq).containsExactly(1, 2);
        assertThat(after.row().remaining()).isEqualTo(money("100"));
    }

    /** Eksik peşinatı sonraki bir tahsilat kapattıysa peşinat satırı olduğu gibi kalır. */
    @Test
    void aDownPaymentCompletedByALaterCollectionStays() {
        LedgerEntryDto sale = create(plannedSale("100").down("40", CASH, null).due(FIRST_DUE, "60"));
        cancel(detail(sale).collections().get(0));
        create(collection(sale, "45"));

        assertRescheduleRejected(sale, due(FIRST_DUE, "100"));
        PlanDetailDto after = instalmentService.reschedule(sale.id(),
                new RescheduleRequest(sale.version(), List.of(due(FIRST_DUE.plusDays(1), "60"))));

        assertThat(after.instalments()).extracting(InstalmentDto::amount).containsExactly(money("40"), money("60"));
        assertThat(after.instalments().get(1).paid()).isEqualTo(money("5"));
    }

    private void assertRescheduleRejected(LedgerEntryDto sale, InstalmentRequest... rows) {
        assertRejected(() -> instalmentService.reschedule(sale.id(),
                new RescheduleRequest(detail(sale).entry().version(), List.of(rows))), INVALID_VALUE);
    }

    // --- Devreden taksit ---

    @Test
    void anOpeningInstalmentIsADebtButNotASale() {
        LocalDate past = TODAY.minusMonths(2);
        LedgerEntryDto plan = create(opening("300").due(past, "100").due(past.plusMonths(4), "200"));

        DayViewDto day = queryService.day(TODAY, null);
        assertThat(day.totals().sales()).isEqualTo(money("0"));
        assertThat(day.checks().total()).isZero();
        assertThat(day.dueInstalments().overdueAmount()).isEqualTo(money("100"));
        assertThat(day.dueInstalments().overdueCount()).isEqualTo(1);
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1000");
        assertThat(detail(plan).row().overdueDays()).isEqualTo(61);
        create(collection(plan, "100"));
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1100");
    }

    // --- Yetki ---

    @Test
    void rightsOfAPlanAreAskedInItsBranchAndInTheReceivingRegister() {
        LedgerEntryDto sale = create(saleWithDownPayment());
        grant("kayitci", merkez, RECORD);
        grant("subeci", sube, MANAGE);
        grant("izleyen", merkez, VIEW);
        grant("izleyen", sube, RECORD);
        RescheduleRequest same = new RescheduleRequest(sale.version(), List.of(due(FIRST_DUE, "10000")));

        login("kayitci", "FINANCE");
        create(collection(sale, "100"));
        assertRejected(() -> create(opening("10").due(FIRST_DUE, "10")), UNAUTHORIZED_ACTION);
        assertRejected(() -> instalmentService.reschedule(sale.id(), same), UNAUTHORIZED_ACTION);
        assertThat(detail(sale).reschedulable()).isFalse();
        assertThat(detail(sale).collectable()).isTrue();

        login("izleyen", "FINANCE");
        assertRejected(() -> create(collection(sale, "100")), UNAUTHORIZED_ACTION);
        create(collection(sale, "100").register(subeKasa.getId()));

        login("subeci", "FINANCE");
        assertRejected(() -> create(collection(sale, "100").register(subeKasa.getId())), RESOURCE_NOT_FOUND);
        assertRejected(() -> detail(sale), RESOURCE_NOT_FOUND);
        assertRejected(() -> instalmentService.reschedule(sale.id(), same), RESOURCE_NOT_FOUND);
    }

    /**
     * Başka mağazanın planına alınan para, alan kasanın mağazasında görünür; planın müşterisi,
     * kimliği ve aranarak bulunması görünmez.
     */
    @Test
    void aCollectionDoesNotRevealTheHiddenPlanItBelongsTo() {
        LedgerEntryDto sale = create(plannedSale("100").due(FIRST_DUE, "100"));
        LedgerEntryDto collected = create(collection(sale, "10").register(subeKasa.getId()).method(TRANSFER)
                .bank(bank.getId()));
        grant("subeci", sube, MANAGE);
        grant("merkezci", merkez, MANAGE);

        assertThat(found("yılmaz")).contains(collected.id(), sale.id());
        login("subeci", "FINANCE");
        LedgerEntryDto row = queryService.day(TODAY, null).collections().get(0);
        assertThat(row.id()).isEqualTo(collected.id());
        assertThat(row.customerName()).isNull();
        assertThat(row.customerPhone()).isNull();
        assertThat(row.planId()).isNull();
        assertThat(row.editable()).isFalse();
        assertThat(found("yılmaz")).isEmpty();
        assertRejected(() -> cancel(collected), UNAUTHORIZED_ACTION);

        login("merkezci", "FINANCE");
        PlanDetailDto detail = detail(sale);
        assertThat(detail.row().collected()).isEqualTo(money("10"));
        assertThat(detail.collections()).isEmpty();
    }

    /** Müşterinin planı olmayan ödemesi: satışa eklenmez, kasaya ya da bankaya girer. */
    @Test
    void aPaymentWithoutAPlanIsCollectedButIsNotASale() {
        LedgerEntryDto cash = create(unplannedCollection("500"));
        create(unplannedCollection("300").method(TRANSFER).bank(bank.getId()).branch(merkez.getId()));
        create(unplannedCollection("200").method(CARD).bank(bank.getId()).commission("4").branch(merkez.getId()));

        assertThat(cash.planId()).isNull();
        assertThat(cash.customerName()).isEqualTo("Murat Demir");
        assertThat(cash.editable()).isTrue();
        DayViewDto day = queryService.day(TODAY, null);
        assertThat(day.totals().sales()).isEqualTo(money("0"));
        assertThat(day.totals().collections()).isEqualTo(money("1000"));
        assertThat(day.collections()).hasSize(3);
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1500");
        assertThat(settlementService.pending()).hasSize(1);
        assertThat(found("murat")).hasSize(3);
    }

    @Test
    void aPaymentWithoutAPlanNeedsTheNameOfTheCustomer() {
        assertRejected(() -> create(unplannedCollection("500").customer("  ", null)), REQUIRED_FIELD_MISSING);
        LedgerEntryDto saved = create(unplannedCollection("500"));
        assertRejected(() -> entryService.update(saved.id(), unplannedCollection("500").customer(null, null)
                .version(saved.version()).build()), REQUIRED_FIELD_MISSING);
    }

    @Test
    void aPaymentWithoutAPlanIsCorrectedAndDeletedButNotMovedToAPlan() {
        LedgerEntryDto plan = create(plannedSale("100").due(FIRST_DUE, "100"));
        LedgerEntryDto saved = create(unplannedCollection("500"));
        assertRejected(() -> entryService.update(saved.id(), unplannedCollection("50").plan(plan.id())
                .version(saved.version()).build()), INVALID_VALUE);

        LedgerEntryDto corrected = entryService.update(saved.id(), unplannedCollection("450")
                .customer("Murat Demirci", null).version(saved.version()).build());
        assertThat(corrected.amount()).isEqualTo(money("450"));
        assertThat(corrected.customerName()).isEqualTo("Murat Demirci");
        assertThat(detail(plan).row().collected()).isEqualTo(money("0"));

        cancel(corrected);
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1000");
    }

    private List<Long> found(String q) {
        return new ArrayList<>(queryService.entries(LedgerFilters.all().q(q).build(), 0, 50).getContent())
                .stream().map(LedgerEntryDto::id).toList();
    }
}
