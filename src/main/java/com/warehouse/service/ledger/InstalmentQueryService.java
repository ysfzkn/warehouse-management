package com.warehouse.service.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.DayViewDto.DueInstalmentsDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.PlanDetailDto;
import com.warehouse.dto.ledger.PlanDetailDto.InstalmentDto;
import com.warehouse.dto.ledger.PlanDetailDto.State;
import com.warehouse.dto.ledger.PlanRowDto;
import com.warehouse.dto.ledger.PlanTotalsDto;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.entity.ledger.LedgerInstalment;
import com.warehouse.enums.ledger.InstalmentPlanState;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.InstalmentPlanQueries;
import com.warehouse.repository.ledger.InstalmentPlanQueries.PlanPage;
import com.warehouse.repository.ledger.InstalmentPlanQueries.Totals;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository.PlanCollected;
import com.warehouse.repository.ledger.LedgerInstalmentRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.PageLimits;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.warehouse.service.ledger.LedgerChecks.found;

/**
 * Taksit planları: liste, toplamlar ve tek planın ayrıntısı. Kişi yalnızca gördüğü mağazaların
 * planlarını okur. Cevabın bütün sorguları aynı anı okur (bkz. {@link LedgerQueryService}).
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class InstalmentQueryService {

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final InstalmentPlanQueries planQueries;
    private final LedgerEntryRepository entryRepository;
    private final LedgerInstalmentRepository instalmentRepository;
    private final BranchRepository branchRepository;
    private final LedgerEntryMapper mapper;

    public InstalmentQueryService(LedgerAccess access, LedgerClock clock, InstalmentPlanQueries planQueries,
                                  LedgerEntryRepository entryRepository,
                                  LedgerInstalmentRepository instalmentRepository,
                                  BranchRepository branchRepository, LedgerEntryMapper mapper) {
        this.access = access;
        this.clock = clock;
        this.planQueries = planQueries;
        this.entryRepository = entryRepository;
        this.instalmentRepository = instalmentRepository;
        this.branchRepository = branchRepository;
        this.mapper = mapper;
    }

    /** Sıradaki vadeye göre eskiden yeniye. {@code state} boşsa açık planlar. */
    public PagedResponse<PlanRowDto> plans(InstalmentPlanState state, String q, Long branchId,
                                           Integer page, Integer size) {
        Set<Long> branchIds = branchId == null ? access.visibleBranchIds() : Set.of(visibleBranch(branchId));
        LocalDate today = clock.today();
        int number = PageLimits.page(page);
        int limit = PageLimits.size(size);
        PlanPage found = planQueries.page(branchIds, today, state == null ? InstalmentPlanState.OPEN : state, q,
                number, limit);
        Totals totals = planQueries.totals(branchIds, today);
        int pages = (int) ((found.total() + limit - 1) / limit);
        return new PagedResponse<>(rows(found.ids(), today), number, limit, found.total(), pages, number == 0,
                number >= pages - 1, Map.of(LedgerQueryService.TOTALS, new PlanTotalsDto(
                        LedgerAmounts.scaled(totals.receivable()), LedgerAmounts.scaled(totals.overdue()),
                        LedgerAmounts.scaled(totals.dueThisMonth()), totals.openCount(), totals.overdueCount())));
    }

    /** İptal edilmiş plan, listede olduğu gibi burada da yoktur. */
    public PlanDetailDto detail(Long planId) {
        LedgerEntry plan = found(Optional.of(access.visibleEntry(planId))
                .filter(entry -> entry.isInstalmentPlan() && entry.getCancelledAt() == null));
        LocalDate today = clock.today();
        List<LedgerEntry> collections = entryRepository
                .findByPlanIdAndCancelledAtIsNullOrderByEntryDateAscIdAsc(planId);
        BigDecimal collected = collections.stream().map(LedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<InstalmentDto> instalments = InstalmentSchedule.allocate(
                instalmentRepository.findByPlanIdOrderBySeq(planId), collected, today);
        Map<Long, LedgerLevel> levels = access.levels();
        List<LedgerEntryDto> visible = mapper.toDtos(collections.stream()
                .filter(collection -> levels.containsKey(branchOf(collection).getId())).toList());
        PlanRowDto row = row(plan, instalments, today);
        boolean open = row.remaining().signum() > 0;
        return new PlanDetailDto(mapper.toDto(plan), row, instalments, visible,
                open && levels.values().stream().anyMatch(level -> level.covers(LedgerLevel.RECORD)),
                open && levels.get(branchOf(plan).getId()) == LedgerLevel.MANAGE);
    }

    /** Bugüne göre; görünürlüğü çağıran denetler. */
    DueInstalmentsDto due(Set<Long> branchIds) {
        Totals totals = planQueries.totals(branchIds, clock.today());
        return new DueInstalmentsDto(totals.overdueCount(), LedgerAmounts.scaled(totals.overdue()),
                totals.todayCount(), LedgerAmounts.scaled(totals.dueToday()));
    }

    /** Planlar, taksitler ve tahsilatlar birer sorguda; sıra {@code ids} sırasıdır. */
    private List<PlanRowDto> rows(List<Long> ids, LocalDate today) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, LedgerEntry> plans = entryRepository.findAll(
                        access.visibleEntries().and(LedgerSpecifications.withIds(ids)), Sort.unsorted()).stream()
                .collect(Collectors.toMap(LedgerEntry::getId, Function.identity()));
        Map<Long, List<LedgerInstalment>> instalments = instalmentRepository
                .findByPlanIdInOrderByPlanIdAscSeqAsc(ids).stream()
                .collect(Collectors.groupingBy(LedgerInstalment::getPlanId));
        Map<Long, BigDecimal> collected = entryRepository.findCollected(ids).stream()
                .collect(Collectors.toMap(PlanCollected::getPlanId, PlanCollected::getAmount));
        return ids.stream().map(id -> row(plans.get(id), InstalmentSchedule.allocate(instalments.get(id),
                collected.getOrDefault(id, BigDecimal.ZERO), today), today)).toList();
    }

    private static PlanRowDto row(LedgerEntry plan, List<InstalmentDto> instalments, LocalDate today) {
        Branch branch = branchOf(plan);
        BigDecimal collected = sum(instalments, InstalmentDto::paid);
        List<InstalmentDto> later = instalments.stream()
                .filter(instalment -> instalment.seq() != LedgerInstalment.DOWN_PAYMENT_SEQ).toList();
        Optional<InstalmentDto> next = instalments.stream()
                .filter(instalment -> instalment.state() != State.PAID).findFirst();
        List<InstalmentDto> overdue = instalments.stream()
                .filter(instalment -> instalment.state() == State.OVERDUE).toList();
        return new PlanRowDto(plan.getId(), plan.getType(), plan.getEntryDate(), plan.getCustomerName(),
                plan.getCustomerPhone(), plan.getDescription(), branch.getId(), branch.getName(),
                LedgerAmounts.scaled(plan.getAmount()), collected,
                LedgerAmounts.scaled(plan.getAmount().subtract(collected)), later.size(),
                (int) later.stream().filter(instalment -> instalment.state() == State.PAID).count(),
                next.map(InstalmentDto::dueDate).orElse(null),
                next.map(InstalmentQueryService::unpaid).orElse(null),
                sum(overdue, InstalmentQueryService::unpaid),
                overdue.isEmpty() ? 0 : ChronoUnit.DAYS.between(overdue.get(0).dueDate(), today));
    }

    private static BigDecimal unpaid(InstalmentDto instalment) {
        return instalment.amount().subtract(instalment.paid());
    }

    private static BigDecimal sum(List<InstalmentDto> instalments, Function<InstalmentDto, BigDecimal> amount) {
        return LedgerAmounts.scaled(instalments.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private Long visibleBranch(Long branchId) {
        // Yönetici için yetki sorusu olmayan mağazada da geçer; önce kayıt aranır.
        Long id = found(branchRepository.findById(branchId)).getId();
        access.require(id, LedgerLevel.VIEW);
        return id;
    }

    private static Branch branchOf(LedgerEntry entry) {
        return entry.getRegister().getBranch();
    }
}
