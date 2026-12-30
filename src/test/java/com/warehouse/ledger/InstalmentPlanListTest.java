package com.warehouse.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.CustomerDto;
import com.warehouse.dto.ledger.DayViewDto.DueInstalmentsDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.PlanRowDto;
import com.warehouse.dto.ledger.PlanTotalsDto;
import com.warehouse.enums.ledger.InstalmentPlanState;
import com.warehouse.service.ledger.CustomerSuggestionService;
import com.warehouse.service.ledger.LedgerQueryService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static com.warehouse.enums.ledger.InstalmentPlanState.ALL;
import static com.warehouse.enums.ledger.InstalmentPlanState.CLOSED;
import static com.warehouse.enums.ledger.InstalmentPlanState.DUE;
import static com.warehouse.enums.ledger.InstalmentPlanState.OPEN;
import static com.warehouse.enums.ledger.InstalmentPlanState.OVERDUE;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kalan ve geciken para SQL'de, tek planın dağılımı Java'da hesaplanır; ikisi aynı şeyi söylemeli.
 * Görünmeyen mağazanın alacağı toplamdan da sızmamalı.
 */
class InstalmentPlanListTest extends InstalmentTestBase {

    @Autowired
    private LedgerQueryService queryService;
    @Autowired
    private CustomerSuggestionService customerService;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private LedgerEntryDto late;
    private LedgerEntryDto today;
    private LedgerEntryDto soon;
    private LedgerEntryDto far;
    private LedgerEntryDto closed;

    @BeforeEach
    void setUpPlans() {
        far = create(plannedSale("100").due(TODAY.plusDays(8), "100"));
        soon = create(plannedSale("200").due(TODAY.plusDays(7), "200"));
        today = create(plannedSale("300").due(TODAY, "100").due(TODAY.plusMonths(1), "200"));
        // 100'ü ödenmiş 300 gecikmiş, ayrıca ay içinde 50.
        late = create(opening("450").due(TODAY.minusMonths(1), "200").due(TODAY.minusDays(3), "100")
                .due(TODAY.plusDays(2), "50").due(TODAY.plusMonths(2), "100"));
        create(collection(late, "100"));
        closed = create(plannedSale("70").due(TODAY.plusDays(1), "70"));
        create(collection(closed, "70"));
        cancel(create(plannedSale("999").due(TODAY, "999")));
        create(plannedSale("5000").register(subeKasa.getId()).due(TODAY, "5000"));
    }

    @Test
    void eachStateListsItsPlansByTheNextDue() {
        assertThat(ids(OVERDUE)).containsExactly(late.id());
        assertThat(ids(DUE)).containsExactly(late.id(), today.id(), soon.id());
        assertThat(ids(OPEN)).containsExactly(late.id(), today.id(), soon.id(), far.id());
        assertThat(ids(CLOSED)).containsExactly(closed.id());
        assertThat(ids(ALL)).containsExactly(late.id(), today.id(), soon.id(), far.id(), closed.id());
        assertThat(ids(null)).isEqualTo(ids(OPEN));
    }

    @Test
    void totalsFollowTheBranchButNotTheStateOrTheSearch() {
        PlanTotalsDto expected = new PlanTotalsDto(money("950"), money("200"), money("250"), 4, 1);

        assertThat(totals(plans(OPEN, null, merkez.getId()))).isEqualTo(expected);
        assertThat(totals(plans(CLOSED, "yok böyle biri", merkez.getId()))).isEqualTo(expected);
        assertThat(totals(plans(OPEN, null, null)).receivable()).isEqualTo(money("5950"));
        assertThat(queryService.day(TODAY, merkez.getId()).dueInstalments())
                .isEqualTo(new DueInstalmentsDto(1, money("200"), 1, money("100")));
    }

    @Test
    void theRowSaysTheSameAsTheTotals() {
        List<PlanRowDto> rows = plans(ALL, null, merkez.getId()).getContent();

        assertThat(rows.stream().map(PlanRowDto::remaining).reduce(money("0"), java.math.BigDecimal::add))
                .isEqualTo(money("950"));
        assertThat(rows.get(0)).satisfies(row -> {
            assertThat(row.overdueAmount()).isEqualTo(money("200"));
            assertThat(row.nextDueDate()).isEqualTo(TODAY.minusMonths(1));
            assertThat(row.nextDueAmount()).isEqualTo(money("100"));
            assertThat(row.overdueDays()).isEqualTo(30);
        });
    }

    @Test
    void plansAreSearchedByNameAndPhone() {
        assertThat(plans(ALL, "ESKI MUSTERI", null).getContent()).extracting(PlanRowDto::planId)
                .containsExactly(late.id());
        assertThat(plans(ALL, "05321112233", merkez.getId()).getTotalElements()).isEqualTo(4);
        assertThat(plans(ALL, "%", null).getContent()).isEmpty();
    }

    /** Numara bir yazımla kaydedilir, başka yazımla aranır; ikisi aynı müşteridir. */
    @ParameterizedTest
    @CsvSource({"05321112233, 0532 111 22 33", "05321112233, +90 (532) 111-22-33", "05321112233, 90532111",
            "0532 111 22 33, +905321112233", "+90 532 111 22 33, 0532-111-2233", "5321112233, 0532 111"})
    void aPhoneIsFoundHoweverItIsTyped(String stored, String typed) {
        LedgerEntryDto plan = create(plannedSale("10").customer("Telefonlu", stored).due(TODAY, "10")
                .register(register(branch("Telefon"), money("0")).getId()));

        assertThat(plans(ALL, typed, null).getContent()).extracting(PlanRowDto::planId).contains(plan.id());
        assertThat(queryService.entries(LedgerFilters.all().q(typed).build(), 0, 50).getContent())
                .extracting(LedgerEntryDto::id).contains(plan.id());
        assertThat(customerService.suggest(typed)).extracting(CustomerDto::phone).contains(stored);
    }

    @Test
    void digitsThatAreNoPhoneFindNothing() {
        assertThat(plans(ALL, "0000000", null).getContent()).isEmpty();
        assertThat(plans(ALL, "0532 111 22 34", null).getContent()).isEmpty();
        assertThat(queryService.entries(LedgerFilters.all().q("0000000").build(), 0, 50).getContent()).isEmpty();
    }

    @Test
    void pagesDoNotOverlap() {
        PagedResponse<PlanRowDto> first = planService.plans(ALL, null, merkez.getId(), 0, 3);
        PagedResponse<PlanRowDto> last = planService.plans(ALL, null, merkez.getId(), 1, 3);

        assertThat(first.getContent()).hasSize(3);
        assertThat(last.getContent()).extracting(PlanRowDto::planId).containsExactly(far.id(), closed.id());
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(last.isLast()).isTrue();
    }

    @Test
    void theOtherBranchLeaksNeitherRowsNorTotals() {
        grant("izleyen", merkez, VIEW);
        login("izleyen", "FINANCE");

        assertThat(ids(ALL)).hasSize(5);
        assertThat(totals(plans(ALL, null, null)).receivable()).isEqualTo(money("950"));
        assertThat(queryService.day(TODAY, null).dueInstalments().todayAmount()).isEqualTo(money("100"));
        assertRejected(() -> plans(ALL, null, sube.getId()), RESOURCE_NOT_FOUND);

        login("yabanci", "FINANCE");
        assertThat(plans(ALL, null, null).getContent()).isEmpty();
        assertThat(totals(plans(ALL, null, null)).receivable()).isEqualTo(money("0"));
    }

    @Test
    void theNumberOfQueriesDoesNotGrowWithThePlans() {
        long few = queriesOf(() -> plans(ALL, null, null));
        for (int i = 0; i < 4; i++) {
            create(collection(create(plannedSale("100").register(register(branch("Mağaza " + i), money("0")).getId())
                    .due(TODAY, "100")), "10"));
        }

        assertThat(queriesOf(() -> plans(ALL, null, null))).isEqualTo(few);
    }

    /** Tahsilatların planları ayrı mağazalarda; liste her biri için ayrıca sormamalı. */
    @Test
    void theNumberOfQueriesDoesNotGrowWithTheCollections() {
        long few = queriesOf(() -> queryService.day(TODAY, null));
        for (int i = 0; i < 4; i++) {
            LedgerEntryDto plan = create(plannedSale("100").on(TODAY.minusDays(1))
                    .register(register(branch("Mağaza " + i), money("0")).getId()).due(TODAY, "100"));
            create(collection(plan, "10"));
        }

        assertThat(queriesOf(() -> queryService.day(TODAY, null))).isEqualTo(few);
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

    private List<Long> ids(InstalmentPlanState state) {
        return plans(state, null, merkez.getId()).getContent().stream().map(PlanRowDto::planId).toList();
    }

    private PagedResponse<PlanRowDto> plans(InstalmentPlanState state, String q, Long branchId) {
        return planService.plans(state, q, branchId, 0, 50);
    }

    private static PlanTotalsDto totals(PagedResponse<PlanRowDto> page) {
        return (PlanTotalsDto) page.getMetadata().get("totals");
    }
}
