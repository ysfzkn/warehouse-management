package com.warehouse.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.ExpenseSummaryDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerTotalsDto;
import com.warehouse.dto.ledger.SettlementDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerEntryService;
import com.warehouse.service.ledger.LedgerQueryService;
import com.warehouse.service.ledger.SettlementService;
import com.warehouse.util.PageLimits;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_DEPOSIT;
import static com.warehouse.enums.ledger.LedgerEntryType.BANK_SETTLEMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.COUNT_SHORTAGE;
import static com.warehouse.enums.ledger.LedgerEntryType.EXPENSE;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_RECEIVABLE;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.TRANSFER;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Aynı para iki kez sayılmamalı, liste ile toplam aynı kayıtları anlatmalı ve görünmeyen
 * mağazanın rakamı listeden, toplamdan ya da özetten sızmamalı.
 */
class LedgerQueryServiceTest extends LedgerTestBase {

    private static final LocalDate YESTERDAY = TODAY.minusDays(1);
    private static final LocalDate EARLIER = LocalDate.of(2026, 12, 10);

    @Autowired
    private LedgerQueryService queryService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private SettlementService settlementService;
    @Autowired
    private DayClosingService closingService;
    @Autowired
    private BankRepository bankRepository;
    @Autowired
    private ExpenseCategoryRepository categoryRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private CashRegister subeKasa;
    private Bank bank;
    private ExpenseCategory category;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, new BigDecimal("1000.00"));
        subeKasa = register(sube, new BigDecimal("1000.00"));
        bank = bank("Deneme Bankası");
        category = category("Deneme gideri");
        grant("izleyen", merkez, VIEW);
        login("admin", "ADMIN");
    }

    // --- Toplamlar ---

    @Test
    void commissionCountsOnceAsExpense() {
        SettlementDto settled = settle(SettlementRequests.of(cardSale(kasa, "10000")).net("9800"));

        assertThat(totals(LedgerFilters.all())).isEqualTo(withoutInstalments(money("10000"), money("0"),
                money("10000"), money("0"), money("200"), money("200"), money("9800"), money("9800")));

        undo(settled);

        assertThat(totals(LedgerFilters.all())).isEqualTo(withoutInstalments(money("10000"), money("0"),
                money("10000"), money("0"), money("0"), money("0"), money("10000"), money("0")));
        assertThat(queryService.expenseSummary(null, null, null))
                .isEqualTo(new ExpenseSummaryDto(money("0"), List.of()));
    }

    @Test
    void salesAreSplitByPaymentMethod() {
        create(sale(kasa, CASH).amount("10"));
        create(sale(kasa, CARD).bank(bank.getId()).amount("20.50"));
        create(sale(kasa, TRANSFER).bank(bank.getId()).amount("30"));
        create(expense("5"));

        assertThat(totals(LedgerFilters.all())).isEqualTo(withoutInstalments(money("60.50"), money("10"),
                money("20.50"), money("30"), money("5"), money("0"), money("55.50"), money("0")));
    }

    @Test
    void bankMovementsNeverChangeSales() {
        create(sale(kasa, CASH).amount("1000"));
        LedgerTotalsDto before = totals(LedgerFilters.all());

        create(LedgerRequests.of(BANK_DEPOSIT).register(kasa.getId()).bank(bank.getId()).amount("300"));
        create(transfer(kasa, subeKasa).amount("100"));
        create(LedgerRequests.of(CASH_IN).register(kasa.getId()).description("Para üstü"));
        create(LedgerRequests.of(CASH_OUT).register(kasa.getId()).description("Patron aldı"));
        LedgerEntryDto receivable = create(LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId()).amount("5000"));
        close(subeKasa, TODAY, "1050", "1100");

        assertThat(totals(LedgerFilters.all())).isEqualTo(before);

        settle(SettlementRequests.of(receivable));
        assertThat(totals(LedgerFilters.all()).sales()).isEqualTo(before.sales());
        assertThat(totals(LedgerFilters.all()).expenses()).isEqualTo(before.expenses());
        assertThat(totals(LedgerFilters.all()).settled()).isEqualTo(money("5000"));
    }

    @Test
    void branchFilterDropsCommission() {
        settle(SettlementRequests.of(cardSale(kasa, "10000")).net("9800"));

        LedgerTotalsDto ofBranch = totals(LedgerFilters.all().branch(merkez.getId()));

        assertThat(ofBranch.sales()).isEqualTo(money("10000"));
        assertThat(ofBranch.expenses()).isEqualTo(money("0"));
        assertThat(ofBranch.settled()).isEqualTo(money("0"));
        // Kart satışı mağazanındır; kasadan geçmediği için kasanın hareketi sayılmaz.
        assertThat(totals(LedgerFilters.all().register(kasa.getId())).sales()).isEqualTo(money("0"));
        assertThat(queryService.day(TODAY, merkez.getId()).totals()).isEqualTo(ofBranch);
        assertThat(queryService.day(TODAY, merkez.getId()).transfers()).isEmpty();
        assertThat(queryService.expenseSummary(null, null, merkez.getId()).lines()).isEmpty();
    }

    @Test
    void totalsCoverWholeFilterNotPage() {
        create(sale(kasa, CASH).amount("1"));
        create(sale(kasa, CASH).amount("2"));
        create(sale(kasa, CASH).amount("4"));

        PagedResponse<LedgerEntryDto> page = queryService.entries(LedgerFilters.all().build(), 0, 1);

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(totalsOf(page).sales()).isEqualTo(money("7"));
    }

    @Test
    void cancelledAreExcludedFromTotalsAndHiddenByDefault() {
        LedgerEntryDto kept = create(sale(kasa, CASH).amount("1000"));
        LedgerEntryDto cancelled = create(sale(kasa, CASH).amount("400"));
        cancel(cancelled);
        SettlementDto undone = settle(SettlementRequests.of(cardSale(subeKasa, "50")).net("40"));
        undo(undone);
        Long waiting = undone.sales().get(0).id();

        PagedResponse<LedgerEntryDto> hidden = list(LedgerFilters.all());
        PagedResponse<LedgerEntryDto> shown = list(LedgerFilters.all().withCancelled());

        assertThat(hidden.getContent()).extracting(LedgerEntryDto::id).containsExactly(waiting, kept.id());
        assertThat(shown.getContent()).extracting(LedgerEntryDto::id)
                .containsExactly(undone.entry().id(), waiting, cancelled.id(), kept.id());
        assertThat(totalsOf(shown)).isEqualTo(totalsOf(hidden));
        assertThat(totalsOf(shown).sales()).isEqualTo(money("1050"));
        assertThat(totalsOf(shown).expenses()).isEqualTo(money("0"));
    }

    // --- Görünürlük ---

    @Test
    void otherBranchNeverLeaksIntoListTotalsOrSummary() {
        LedgerEntryDto own = create(sale(kasa, CASH).amount("100"));
        create(sale(subeKasa, CASH).amount("5000"));
        create(expense("70").register(subeKasa.getId()));
        login("izleyen", "FINANCE");

        PagedResponse<LedgerEntryDto> page = list(LedgerFilters.all().withCancelled());
        DayViewDto day = queryService.day(TODAY, null);

        assertThat(page.getContent()).extracting(LedgerEntryDto::id).containsExactly(own.id());
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(totalsOf(page).sales()).isEqualTo(money("100"));
        assertThat(totalsOf(page).expenses()).isEqualTo(money("0"));
        assertThat(day.totals()).isEqualTo(totalsOf(page));
        assertThat(day.income()).extracting(LedgerEntryDto::id).containsExactly(own.id());
        assertThat(day.expenses()).isEmpty();
        assertThat(day.registers()).extracting(DayViewDto.RegisterDayDto::registerId).containsExactly(kasa.getId());
        assertThat(queryService.expenseSummary(null, null, null).lines()).isEmpty();
    }

    @Test
    void whoeverSeesNoBranchGetsNothing() {
        create(sale(kasa, CASH));
        login("yabanci", "STOCK_IN");

        assertThat(list(LedgerFilters.all()).getContent()).isEmpty();
        assertThat(totals(LedgerFilters.all()).sales()).isEqualTo(money("0"));
        assertThat(queryService.day(TODAY, null).registers()).isEmpty();
        assertThat(queryService.creators()).isEmpty();
    }

    @Test
    void commissionOfPartlyVisibleSettlementIsHidden() {
        LedgerEntryDto own = cardSale(kasa, "100");
        SettlementDto settled = settle(SettlementRequests.of(own, cardSale(subeKasa, "50")).net("130"));
        login("izleyen", "FINANCE");

        assertSeesOnlyTheSale(own, "100");

        grant("izleyen", sube, VIEW);
        assertThat(totals(LedgerFilters.all()).commission()).isEqualTo(money("20"));
        assertThat(totals(LedgerFilters.all()).settled()).isEqualTo(money("130"));
        assertThat(queryService.day(TODAY, null).transfers()).extracting(LedgerEntryDto::id)
                .containsExactly(settled.entry().id());
        assertThat(queryService.expenseSummary(null, null, null).total()).isEqualTo(money("20"));
    }

    /** Geri alınan ödemenin satışı kalmaz; "bütün satışları görünür" demek o zaman herkese doğru olurdu. */
    @Test
    void anUndoneSettlementOfTwoBranchesStaysHidden() {
        LedgerEntryDto own = cardSale(kasa, "100");
        SettlementDto settled = settle(SettlementRequests.of(own, cardSale(subeKasa, "50")).net("130"));
        undo(settled);

        assertThat(list(LedgerFilters.all().withCancelled()).getContent()).extracting(LedgerEntryDto::id)
                .contains(settled.entry().id());
        login("izleyen", "FINANCE");
        assertSeesOnlyTheSale(own, "100");
    }

    @Test
    void aSettlementWithAnOpeningReceivableIsAdminOnly() {
        LedgerEntryDto own = cardSale(kasa, "1000");
        LedgerEntryDto receivable = create(LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId()).amount("5000"));
        settle(SettlementRequests.of(own, receivable).net("5900"));

        assertThat(totals(LedgerFilters.all()).commission()).isEqualTo(money("100"));
        assertThat(queryService.expenseSummary(null, null, null).total()).isEqualTo(money("100"));
        login("izleyen", "FINANCE");
        assertSeesOnlyTheSale(own, "1000");
    }

    /** Yetkisiz mağaza, olmayan mağazayla aynı cevabı alır; kasa adı ve bakiyesi de verilmez. */
    @Test
    void askingForAHiddenBranchOrRegisterLooksMissing() {
        create(transfer(kasa, subeKasa));
        login("izleyen", "FINANCE");

        for (Long branchId : List.of(sube.getId(), -1L)) {
            assertRejected(() -> queryService.day(TODAY, branchId), RESOURCE_NOT_FOUND);
            assertRejected(() -> list(LedgerFilters.all().branch(branchId)), RESOURCE_NOT_FOUND);
            assertRejected(() -> queryService.expenseSummary(null, null, branchId), RESOURCE_NOT_FOUND);
        }
        assertRejected(() -> list(LedgerFilters.all().register(subeKasa.getId())), RESOURCE_NOT_FOUND);
        assertRejected(() -> list(LedgerFilters.all().register(-1L)), RESOURCE_NOT_FOUND);
        login("admin", "ADMIN");
        assertRejected(() -> queryService.day(TODAY, -1L), RESOURCE_NOT_FOUND);
    }

    @Test
    void hiddenCounterRegisterNameIsMasked() {
        create(transfer(kasa, subeKasa));
        create(transfer(subeKasa, kasa));
        login("izleyen", "FINANCE");

        List<LedgerEntryDto> rows = list(LedgerFilters.all()).getContent();

        assertThat(rows).extracting(LedgerEntryDto::registerName).containsExactly("Başka mağaza", "Merkez kasa");
        assertThat(rows).extracting(LedgerEntryDto::counterRegisterName)
                .containsExactly("Merkez kasa", "Başka mağaza");
        assertThat(rows).extracting(LedgerEntryDto::branchName).containsExactly("Başka mağaza", "Merkez");
        assertThat(queryService.day(TODAY, null).transfers()).isEqualTo(rows);
    }

    @Test
    void creatorsAreThoseOfVisibleEntries() {
        grant("mudur", merkez, MANAGE);
        grant("mudur", sube, MANAGE);
        grant("subeci", sube, MANAGE);
        create(sale(kasa, CASH));
        login("mudur", "FINANCE");
        create(sale(kasa, CASH));
        create(sale(kasa, CASH));
        login("subeci", "FINANCE");
        create(sale(subeKasa, CASH));

        login("admin", "ADMIN");
        assertThat(queryService.creators()).containsExactly("admin", "mudur", "subeci");
        login("izleyen", "FINANCE");
        assertThat(queryService.creators()).containsExactly("admin", "mudur");
    }

    // --- Süzgeçler ---

    static Stream<Arguments> filters() {
        return Stream.of(
                filter("from", (t, f) -> f.from(TODAY), "şube satışı", "gider", "nakit satış"),
                filter("to", (t, f) -> f.to(EARLIER), "eski satış"),
                filter("from ve to", (t, f) -> f.from(YESTERDAY).to(YESTERDAY), "kart satışı"),
                filter("branchId", (t, f) -> f.branch(t.sube.getId()), "şube satışı"),
                filter("registerId", (t, f) -> f.register(t.subeKasa.getId()), "şube satışı"),
                filter("type", (t, f) -> f.type(EXPENSE), "gider"),
                filter("method", (t, f) -> f.method(CARD), "kart satışı"),
                filter("bankId", (t, f) -> f.bank(t.bank.getId()), "kart satışı"),
                filter("categoryId", (t, f) -> f.category(t.category.getId()), "gider"),
                filter("createdBy", (t, f) -> f.createdBy("mudur"), "şube satışı"),
                filter("createdBy tam eşleşir", (t, f) -> f.createdBy("mud")),
                filter("createdBy boş", (t, f) -> f.createdBy(" ").to(EARLIER), "eski satış"),
                filter("q", (t, f) -> f.q("kart"), "kart satışı"),
                filter("q gider türünde", (t, f) -> f.q("DENEME GİDERİ"), "gider"),
                filter("q boş", (t, f) -> f.q(" ").to(EARLIER), "eski satış"),
                filter("hepsi birden", (t, f) -> f.from(EARLIER).to(TODAY).branch(t.merkez.getId())
                        .register(t.kasa.getId()).type(EXPENSE).method(CASH).category(t.category.getId())
                        .createdBy("admin").q("gider").withCancelled(), "gider"),
                filter("banka ile hepsi", (t, f) -> f.from(EARLIER).to(TODAY).branch(t.merkez.getId())
                        .type(SALE).method(CARD).bank(t.bank.getId())
                        .createdBy("admin").q("satış"), "kart satışı"));
    }

    private static Arguments filter(String name, BiConsumer<LedgerQueryServiceTest, LedgerFilters> narrow,
                                    String... expected) {
        return arguments(name, narrow, List.of(expected));
    }

    /** Toplam da aynı süzgeçten geçmeli: her durumda listelenen satırların toplamına eşittir. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void eachFilterNarrowsTheList(String name, BiConsumer<LedgerQueryServiceTest, LedgerFilters> narrow,
                                  List<String> expected) {
        grant("mudur", sube, MANAGE);
        create(sale(kasa, CASH).amount("1").on(EARLIER).description("eski satış"));
        create(sale(kasa, CARD).bank(bank.getId()).amount("2").on(YESTERDAY).description("kart satışı"));
        create(sale(kasa, CASH).amount("4").description("nakit satış"));
        create(expense("8").description("gider"));
        login("mudur", "FINANCE");
        create(sale(subeKasa, CASH).amount("16").description("şube satışı"));

        for (String[] caller : new String[][]{{"admin", "ADMIN"}, {"iki-magaza", "FINANCE"}}) {
            if (caller[1].equals("FINANCE")) {
                grant(caller[0], merkez, VIEW);
                grant(caller[0], sube, VIEW);
            }
            login(caller[0], caller[1]);
            LedgerFilters filter = LedgerFilters.all();
            narrow.accept(this, filter);

            PagedResponse<LedgerEntryDto> page = list(filter);

            assertThat(page.getContent()).as(caller[0]).extracting(LedgerEntryDto::description)
                    .containsExactlyElementsOf(expected);
            assertThat(totalsOf(page).sales()).isEqualTo(sum(page.getContent(), true));
            assertThat(totalsOf(page).expenses()).isEqualTo(sum(page.getContent(), false));
        }
    }

    /** Kesinti satışın değil paranın yattığı günün gideridir ve yalnızca ödemenin kendisiyle süzülür. */
    @Test
    void commissionFollowsTheSettlementRowUnderEveryFilter() {
        LedgerEntryDto sale = create(sale(kasa, CARD).bank(bank.getId()).amount("1000").on(EARLIER));
        settle(SettlementRequests.of(sale).net("980").on(TODAY));

        assertCommission("20", "980", LedgerFilters.all().bank(bank.getId()));
        assertCommission("20", "980", LedgerFilters.all().type(BANK_SETTLEMENT));
        assertCommission("20", "980", LedgerFilters.all().from(TODAY));
        assertCommission("20", "980", LedgerFilters.all().createdBy("admin"));
        assertCommission("20", "980", LedgerFilters.all().q("deneme bankası ödemesi"));
        assertCommission("0", "0", LedgerFilters.all().to(EARLIER));
        assertCommission("0", "0", LedgerFilters.all().type(SALE));
        assertCommission("0", "0", LedgerFilters.all().method(CARD));
        assertCommission("0", "0", LedgerFilters.all().bank(bank("Başka Banka").getId()));
        assertThat(totals(LedgerFilters.all().from(TODAY)).sales()).isEqualTo(money("0"));
        assertThat(totals(LedgerFilters.all().to(EARLIER)).sales()).isEqualTo(money("1000"));
    }

    private void assertCommission(String commission, String settled, LedgerFilters filter) {
        assertThat(totals(filter)).as(filter.build().toString()).satisfies(totals -> {
            assertThat(totals.commission()).isEqualTo(money(commission));
            assertThat(totals.settled()).isEqualTo(money(settled));
            assertThat(totals.expenses()).isEqualTo(money(commission));
        });
    }

    @Test
    void turkishSearchIgnoresCase() {
        LedgerEntryDto bill = create(expense("10").description("IŞIK faturası"));
        create(expense("10").description("Su faturası"));

        for (String query : List.of("ışık", "IŞIK", "isik fat")) {
            assertThat(list(LedgerFilters.all().q(query)).getContent()).as(query)
                    .extracting(LedgerEntryDto::id).containsExactly(bill.id());
        }
    }

    /** Joker karakter olduğu gibi aranır; "%" bütün kayıtları getirmemeli. */
    @ParameterizedTest
    @ValueSource(strings = {"%", "_", "\\", "s_t", "sa%s"})
    void wildcardsInTheSearchMatchNothing(String query) {
        create(sale(kasa, CASH).description("satis"));

        assertThat(list(LedgerFilters.all().q(query)).getContent()).isEmpty();
        assertThat(totals(LedgerFilters.all().q(query)).sales()).isEqualTo(money("0"));
    }

    @Test
    void anIncomingTransferIsFoundFromTheReceivingSide() {
        LedgerEntryDto transfer = create(transfer(kasa, subeKasa));
        create(sale(kasa, CASH));

        assertThat(list(LedgerFilters.all().branch(sube.getId())).getContent())
                .extracting(LedgerEntryDto::id).containsExactly(transfer.id());
        assertThat(list(LedgerFilters.all().register(subeKasa.getId())).getContent())
                .extracting(LedgerEntryDto::id).containsExactly(transfer.id());
        assertThat(queryService.day(TODAY, sube.getId()).transfers())
                .extracting(LedgerEntryDto::id).containsExactly(transfer.id());
        assertThat(list(LedgerFilters.all()).getTotalElements()).isEqualTo(2);
    }

    @Test
    void aReversedRangeIsRejected() {
        assertRejected(() -> list(LedgerFilters.all().from(TODAY).to(YESTERDAY)), INVALID_VALUE);
        assertRejected(() -> queryService.expenseSummary(TODAY, YESTERDAY, null), INVALID_VALUE);
        assertRejected(() -> queryService.day(null, null), REQUIRED_FIELD_MISSING);
    }

    // --- Sayfalama ---

    @Test
    void pagingReturnsEachEntryOfTheSameDayOnce() {
        List<Long> newestFirst = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            newestFirst.add(0, create(sale(kasa, CASH)).id());
        }
        newestFirst.add(create(sale(kasa, CASH).on(YESTERDAY)).id());

        List<Long> paged = IntStream.range(0, 3)
                .mapToObj(page -> queryService.entries(LedgerFilters.all().build(), page, 2))
                .flatMap(page -> page.getContent().stream())
                .map(LedgerEntryDto::id)
                .toList();

        assertThat(paged).containsExactlyElementsOf(newestFirst);
    }

    @Test
    void pageSizeIsCapped() {
        assertThat(queryService.entries(LedgerFilters.all().build(), -1, 1_000_000)).satisfies(page -> {
            assertThat(page.getSize()).isEqualTo(PageLimits.MAX_SIZE);
            assertThat(page.getPage()).isZero();
        });
        assertThat(queryService.entries(LedgerFilters.all().build(), null, null).getSize())
                .isEqualTo(PageLimits.DEFAULT_SIZE);
    }

    @Test
    void theNumberOfQueriesDoesNotGrowWithTheRows() {
        oneOfEach(kasa, subeKasa);
        grant("izleyen", sube, VIEW);
        long few = queriesOf(this::readAsViewer);

        // Her turda her ilişki yenidir: birini ayrı sorguyla okuyan liste turla birlikte büyür.
        for (int i = 0; i < 4; i++) {
            bank = bank("Banka " + i);
            category = category("Gider " + i);
            Branch selling = branch("Satan " + i);
            grant("izleyen", selling, VIEW);
            oneOfEach(register(selling, BigDecimal.ZERO), register(branch("Alan " + i), BigDecimal.ZERO));
        }

        assertThat(queriesOf(this::readAsViewer)).isEqualTo(few);
    }

    @Test
    void theNumberOfQueriesOfADayDoesNotGrowWithTheRegisters() {
        create(sale(kasa, CASH));
        close(subeKasa, TODAY, "1000", "1000");
        long few = queriesOf(() -> queryService.day(TODAY, null));

        for (int i = 0; i < 4; i++) {
            CashRegister another = register(branch("Mağaza " + i), new BigDecimal("1000.00"));
            create(sale(another, CASH));
            close(another, TODAY, "1100", "1100");
        }

        assertThat(queriesOf(() -> queryService.day(TODAY, null))).isEqualTo(few);
        assertThat(queryService.day(TODAY, null).registers()).hasSize(6);
    }

    // --- Gider özeti ---

    @Test
    void expensesAreSummedByCategoryFromTheLargest() {
        ExpenseCategory other = category("Başka gider");
        create(expense("10"));
        create(expense("15"));
        create(expense("300").category(other.getId()));
        create(expense("9").on(EARLIER));
        cancel(create(expense("500")));
        settle(SettlementRequests.of(cardSale(kasa, "1000")).net("900"));

        ExpenseSummaryDto summary = queryService.expenseSummary(YESTERDAY, TODAY, null);

        assertThat(summary).isEqualTo(new ExpenseSummaryDto(money("425"), List.of(
                new ExpenseSummaryDto.Line(other.getId(), "Başka gider", money("300")),
                new ExpenseSummaryDto.Line(null, "Banka kesintisi", money("100")),
                new ExpenseSummaryDto.Line(category.getId(), "Deneme gideri", money("25")))));
        assertThat(summary.total())
                .isEqualTo(totals(LedgerFilters.all().from(YESTERDAY).to(TODAY)).expenses());
    }

    // --- Gün görünümü ---

    @Test
    void daySortsNewestFirstAndReportsRegisterBalances() {
        LedgerEntryDto first = create(sale(kasa, CASH).amount("500"));
        LedgerEntryDto second = create(sale(subeKasa, CASH).amount("50"));
        LedgerEntryDto spent = create(expense("200"));
        LedgerEntryDto deposited = create(LedgerRequests.of(BANK_DEPOSIT).register(kasa.getId())
                .bank(bank.getId()).amount("300"));
        cancel(create(sale(kasa, CASH).amount("7")));
        create(sale(kasa, CASH).amount("11").on(YESTERDAY));

        DayViewDto day = queryService.day(TODAY, null);

        assertThat(day.date()).isEqualTo(TODAY);
        assertThat(day.income()).extracting(LedgerEntryDto::id).containsExactly(second.id(), first.id());
        assertThat(day.expenses()).extracting(LedgerEntryDto::id).containsExactly(spent.id());
        assertThat(day.transfers()).extracting(LedgerEntryDto::id).containsExactly(deposited.id());
        assertThat(day.totals().net()).isEqualTo(money("350"));
        assertThat(day.registers()).containsExactly(
                new DayViewDto.RegisterDayDto(kasa.getId(), "Merkez kasa", "Merkez", money("1011"), null, true,
                        false),
                new DayViewDto.RegisterDayDto(subeKasa.getId(), "Şube kasa", "Şube", money("1050"), null, true,
                        false));
        assertThat(queryService.day(YESTERDAY, merkez.getId()).registers()).singleElement()
                .satisfies(register -> assertThat(register.balance()).isEqualTo(money("1011")));
    }

    @Test
    void everyBankAndCashMovementIsUnderTransfers() {
        create(LedgerRequests.of(CASH_IN).register(kasa.getId()).description("Para üstü"));
        create(LedgerRequests.of(CASH_OUT).register(kasa.getId()).description("Patron aldı"));
        create(transfer(kasa, subeKasa));
        settle(SettlementRequests.of(cardSale(kasa, "100")));
        close(kasa, TODAY, "890", "900");

        assertThat(queryService.day(TODAY, null).transfers()).extracting(LedgerEntryDto::type)
                .containsExactly(COUNT_SHORTAGE, BANK_SETTLEMENT, REGISTER_TRANSFER, CASH_OUT, CASH_IN);
    }

    @Test
    void aRegisterIsListedFromItsOpeningDay() {
        LocalDate opening = kasa.getOpeningDate();

        assertThat(queryService.day(opening.minusDays(1), null).registers()).isEmpty();
        assertThat(queryService.day(opening, null).registers()).hasSize(2);
    }

    @Test
    void anInactiveRegisterIsListedOnlyWhenTheDayConcernsIt() {
        LocalDate countedDay = EARLIER;
        create(LedgerRequests.of(CASH_OUT).register(kasa.getId()).amount("1000").on(EARLIER)
                .description("Kasa boşaltıldı"));
        close(kasa, countedDay, "0", "0");
        deactivate(kasa);
        deactivate(subeKasa);

        assertThat(registerIds(TODAY)).as("boş pasif kasa").containsExactly(subeKasa.getId());
        assertThat(registerIds(countedDay)).as("o gün sayılmış").containsExactly(kasa.getId(), subeKasa.getId());
        assertThat(registerIds(countedDay.minusDays(1))).as("o gün nakit varmış")
                .containsExactly(kasa.getId(), subeKasa.getId());
        assertThat(queryService.day(TODAY, null).registers()).allMatch(register -> !register.closable());
    }

    @Test
    void aReopenedClosingIsNotShownAndTheNewOneIs() {
        Long first = close(kasa, TODAY, "950", "1000");
        assertThat(registerDay(TODAY)).satisfies(day -> {
            assertThat(day.closing().id()).isEqualTo(first);
            assertThat(day.closing().difference()).isEqualTo(money("-50"));
            assertThat(day.closing().reopenable()).isTrue();
            assertThat(day.balance()).isEqualTo(money("950"));
            assertThat(day.locked()).isTrue();
            assertThat(day.closable()).isFalse();
        });

        closingService.reopen(first, new CancelRequest("Yanlış sayım", null));
        assertThat(registerDay(TODAY)).satisfies(day -> {
            assertThat(day.closing()).isNull();
            assertThat(day.locked()).isFalse();
            assertThat(day.closable()).isTrue();
        });

        Long second = close(kasa, TODAY, "1000", "1000");
        assertThat(registerDay(TODAY).closing().id()).isEqualTo(second);
    }

    @Test
    void aDayBeforeTheLatestClosingIsLockedWithoutAClosingOfItsOwn() {
        close(kasa, EARLIER, "1000", "1000");
        close(kasa, YESTERDAY, "1000", "1000");

        assertThat(registerDay(YESTERDAY.minusDays(1))).satisfies(day -> {
            assertThat(day.closing()).isNull();
            assertThat(day.locked()).isTrue();
            assertThat(day.closable()).isFalse();
        });
        assertThat(registerDay(EARLIER).closing().reopenable()).isFalse();
        assertThat(registerDay(YESTERDAY).closing().reopenable()).isTrue();
        assertThat(registerDay(TODAY).locked()).isFalse();
    }

    /** "Say ve kapat" yalnızca gerçekten kapatabilecek kişiye sunulur. */
    @Test
    void closableFollowsTheRightAndTheDate() {
        grant("kayitci", merkez, RECORD);
        grant("mudur", merkez, MANAGE);

        login("kayitci", "FINANCE");
        assertThat(registerDay(TODAY).closable()).isFalse();
        login("mudur", "FINANCE");
        assertThat(registerDay(TODAY).closable()).isTrue();
        assertThat(registerDay(TODAY.plusDays(1)).closable()).isFalse();
        close(kasa, TODAY, "1000", "1000");
        assertThat(registerDay(TODAY).closing().reopenable()).isTrue();
        login("kayitci", "FINANCE");
        assertThat(registerDay(TODAY).closing().reopenable()).isFalse();
    }

    @Test
    void theDayOfAnInactiveBranchIsNotClosable() {
        merkez.setActive(false);
        branchRepository.saveAndFlush(merkez);

        assertThat(registerDay(TODAY).closable()).isFalse();
        assertRejected(() -> close(kasa, TODAY, "1000", "1000"), INVALID_VALUE);
    }

    private void assertSeesOnlyTheSale(LedgerEntryDto sale, String amount) {
        PagedResponse<LedgerEntryDto> page = list(LedgerFilters.all().withCancelled());
        assertThat(page.getContent()).extracting(LedgerEntryDto::id).containsExactly(sale.id());
        assertThat(totalsOf(page)).isEqualTo(withoutInstalments(money(amount), money("0"), money(amount),
                money("0"), money("0"), money("0"), money(amount), money("0")));
        assertThat(queryService.day(TODAY, null).totals()).isEqualTo(totalsOf(page));
        assertThat(queryService.day(TODAY, null).transfers()).isEmpty();
        assertThat(queryService.expenseSummary(null, null, null).total()).isEqualTo(money("0"));
    }

    /** Listenin okuduğu her ilişki: banka, gider türü, iki kasa, bağlı ödeme. */
    private void oneOfEach(CashRegister register, CashRegister counter) {
        create(sale(register, CASH).amount("500"));
        create(expense("10").register(register.getId()));
        create(transfer(register, counter));
        settle(SettlementRequests.of(cardSale(register, "100")).net("90"));
    }

    private void readAsViewer() {
        login("izleyen", "FINANCE");
        assertThat(list(LedgerFilters.all()).getContent()).isNotEmpty();
        login("admin", "ADMIN");
    }

    private long queriesOf(Runnable read) {
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            read.run();
            return statistics.getPrepareStatementCount();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private PagedResponse<LedgerEntryDto> list(LedgerFilters filter) {
        return queryService.entries(filter.build(), 0, PageLimits.MAX_SIZE);
    }

    private LedgerTotalsDto totals(LedgerFilters filter) {
        return totalsOf(list(filter));
    }

    private static LedgerTotalsDto totalsOf(PagedResponse<LedgerEntryDto> page) {
        return (LedgerTotalsDto) page.getMetadata().get("totals");
    }

    /** Taksitli satışı ve tahsilatı olmayan defterin toplamları. */
    private static LedgerTotalsDto withoutInstalments(BigDecimal sales, BigDecimal cash, BigDecimal card,
                                                      BigDecimal transfer, BigDecimal expenses, BigDecimal commission,
                                                      BigDecimal net, BigDecimal settled) {
        return new LedgerTotalsDto(sales, cash, card, transfer, expenses, commission, net, settled,
                money("0"), money("0"), money("0"), money("0"), money("0"));
    }

    private DayViewDto.RegisterDayDto registerDay(LocalDate date) {
        return queryService.day(date, merkez.getId()).registers().get(0);
    }

    private List<Long> registerIds(LocalDate date) {
        return queryService.day(date, null).registers().stream()
                .map(DayViewDto.RegisterDayDto::registerId).toList();
    }

    private static BigDecimal sum(List<LedgerEntryDto> rows, boolean sales) {
        return rows.stream()
                .filter(row -> row.type() == (sales ? SALE : EXPENSE))
                .map(LedgerEntryDto::amount)
                .reduce(money("0"), BigDecimal::add);
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount).setScale(2);
    }

    private LedgerEntryDto create(LedgerRequests request) {
        return entryService.create(request.build());
    }

    private void cancel(LedgerEntryDto entry) {
        entryService.cancel(entry.id(), new CancelRequest("Yanlış", entry.version()));
    }

    private SettlementDto settle(SettlementRequests request) {
        return settlementService.settle(request.build());
    }

    private void undo(SettlementDto settled) {
        settlementService.cancel(settled.entry().id(), new CancelRequest("Yanlış", settled.entry().version()));
    }

    private Long close(CashRegister register, LocalDate date, String counted, String expected) {
        return closingService.close(new DayClosingRequest(register.getId(), date, new BigDecimal(counted),
                new BigDecimal(expected))).id();
    }

    private LedgerEntryDto cardSale(CashRegister register, String amount) {
        return create(sale(register, CARD).bank(bank.getId()).amount(amount));
    }

    private static LedgerRequests sale(CashRegister register, LedgerPaymentMethod method) {
        return LedgerRequests.of(SALE).register(register.getId()).method(method);
    }

    private LedgerRequests expense(String amount) {
        return LedgerRequests.of(EXPENSE).register(kasa.getId()).method(CASH).category(category.getId())
                .amount(amount);
    }

    private static LedgerRequests transfer(CashRegister from, CashRegister to) {
        return LedgerRequests.of(REGISTER_TRANSFER).register(from.getId()).counter(to.getId());
    }

    private void deactivate(CashRegister register) {
        register.setActive(false);
        cashRegisterRepository.saveAndFlush(register);
    }

    private Bank bank(String name) {
        Bank created = new Bank();
        created.setName(name);
        return bankRepository.save(created);
    }

    private ExpenseCategory category(String name) {
        ExpenseCategory created = new ExpenseCategory();
        created.setName(name);
        return categoryRepository.save(created);
    }
}
