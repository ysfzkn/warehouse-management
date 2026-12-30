package com.warehouse.service.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.LedgerAuditDto;
import com.warehouse.dto.ledger.LedgerAuditFilter;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.entity.ledger.LedgerHistory;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerHistoryRepository;
import com.warehouse.repository.ledger.LedgerHistorySpecifications;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.PageLimits;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.requireOrdered;

/**
 * "İşlem kayıtları": Günlük'te kim, ne zaman, neyi girdi, düzeltti, iptal etti, hangi günü kapattı
 * ve açtı. Yönetici hepsini, mağaza yöneten kişi yalnızca yönettiği mağazaların kayıtlarını görür.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class LedgerAuditService {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "changedAt", "id");
    private static final String BRANCH_NAME = "branchName";
    private static final LedgerAuditFilter EVERYTHING =
            new LedgerAuditFilter(null, null, null, null, null, null, null);

    private final LedgerAccess access;
    private final BranchRepository branchRepository;
    private final LedgerHistoryRepository historyRepository;
    private final LedgerEntryRepository entryRepository;
    private final DayClosingRepository closingRepository;
    private final LedgerHistoryService history;
    private final LedgerEntryMapper mapper;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;

    public LedgerAuditService(LedgerAccess access, BranchRepository branchRepository,
                              LedgerHistoryRepository historyRepository, LedgerEntryRepository entryRepository,
                              DayClosingRepository closingRepository, LedgerHistoryService history,
                              LedgerEntryMapper mapper, ObjectMapper objectMapper, EntityManager entityManager) {
        this.access = access;
        this.branchRepository = branchRepository;
        this.historyRepository = historyRepository;
        this.entryRepository = entryRepository;
        this.closingRepository = closingRepository;
        this.history = history;
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
    }

    /** Yeniden eskiye. */
    public PagedResponse<LedgerAuditDto> list(LedgerAuditFilter filter, Integer page, Integer size) {
        requireOrdered(filter.from(), filter.to());
        Specification<LedgerHistory> wanted = managedMatching(filter);
        Page<LedgerHistory> found = historyRepository.findAll(wanted,
                PageRequest.of(PageLimits.page(page), PageLimits.size(size), NEWEST_FIRST));
        return new PagedResponse<>(toDtos(found.getContent()), found.getNumber(), found.getSize(),
                found.getTotalElements(), found.getTotalPages(), found.isFirst(), found.isLast(), Map.of());
    }

    /** "Kim yaptı" süzgecinin seçenekleri. */
    public List<String> people() {
        Specification<LedgerHistory> wanted = managedMatching(EVERYTHING);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<String> query = cb.createQuery(String.class);
        Root<LedgerHistory> row = query.from(LedgerHistory.class);
        query.select(row.get("changedBy")).distinct(true).where(wanted.toPredicate(row, query, cb))
                .orderBy(cb.asc(row.get("changedBy")));
        return entityManager.createQuery(query).getResultList();
    }

    private Specification<LedgerHistory> managedMatching(LedgerAuditFilter filter) {
        Set<Long> managed = access.levels().entrySet().stream()
                .filter(branch -> branch.getValue() == LedgerLevel.MANAGE)
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        if (managed.isEmpty() && !access.isAdmin()) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION);
        }
        if (filter.branchId() != null) {
            access.require(found(branchRepository.findById(filter.branchId())).getId(), LedgerLevel.MANAGE);
        }
        return LedgerHistorySpecifications.matching(filter, managed, access.isAdmin());
    }

    private List<LedgerAuditDto> toDtos(List<LedgerHistory> rows) {
        List<LedgerEntry> entries = entryRepository.findAll(
                LedgerSpecifications.withIds(subjectsOf(rows, LedgerHistoryService.ENTRY)), Sort.unsorted());
        Map<Long, LedgerEntry> entriesById = entries.stream()
                .collect(Collectors.toMap(LedgerEntry::getId, Function.identity()));
        Map<Long, LedgerEntryDto> shown = mapper.toDtos(entries).stream()
                .collect(Collectors.toMap(LedgerEntryDto::id, Function.identity()));
        Map<Long, DayClosing> closings = closingRepository
                .findAllById(subjectsOf(rows, LedgerHistoryService.CLOSING)).stream()
                .collect(Collectors.toMap(DayClosing::getId, Function.identity()));
        Map<Long, JsonNode> firstEntryValues = firstValuesOf(rows, LedgerHistoryService.ENTRY);
        Map<Long, JsonNode> firstClosingValues = firstValuesOf(rows, LedgerHistoryService.CLOSING);
        Set<Long> visible = access.levels().keySet();
        return rows.stream().map(row -> {
            boolean ofEntry = LedgerHistoryService.ENTRY.equals(row.getSubjectType());
            Object current = ofEntry ? LedgerEntrySnapshot.of(entriesById.get(row.getSubjectId()))
                    : ClosingSnapshot.of(closings.get(row.getSubjectId()));
            JsonNode before = history.fromJson(row.getBeforeJson());
            JsonNode after = startsUnknown(row)
                    ? Optional.ofNullable((ofEntry ? firstEntryValues : firstClosingValues).get(row.getSubjectId()))
                            .orElseGet(() -> objectMapper.valueToTree(current))
                    : history.fromJson(row.getAfterJson());
            if (ofEntry) {
                LedgerEntrySnapshot.hideNames(before, visible);
                LedgerEntrySnapshot.hideNames(after, visible);
            } else {
                String branchName = closings.get(row.getSubjectId()).getRegister().getBranch().getName();
                nameBranch(before, branchName);
                nameBranch(after, branchName);
            }
            return new LedgerAuditDto(row.getId(), row.getSubjectType(), row.getSubjectId(), row.getAction(),
                    row.getChangedBy(), row.getChangedAt(), row.getReason(), before, after,
                    ofEntry ? shown.get(row.getSubjectId()) : null);
        }).toList();
    }

    /** V125 öncesindeki girişin ve gün kapatmanın ilk hâli saklanmamıştır. */
    private static boolean startsUnknown(LedgerHistory row) {
        return row.getAfterJson() == null && (LedgerHistoryService.CREATE.equals(row.getAction())
                || LedgerHistoryService.CLOSE.equals(row.getAction()));
    }

    /**
     * İlk hâli saklanmamış olanların, ilk değişikliklerinden önceki hâli. Hiç değişmemiş olan
     * bulunmaz; onun ilk hâli şimdikidir.
     */
    private Map<Long, JsonNode> firstValuesOf(List<LedgerHistory> rows, String subjectType) {
        Set<Long> ids = subjectsOf(rows.stream().filter(LedgerAuditService::startsUnknown).toList(), subjectType);
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, JsonNode> first = new HashMap<>();
        historyRepository.findBySubjectTypeAndSubjectIdInAndBeforeJsonIsNotNullOrderByChangedAtAscIdAsc(
                subjectType, ids).forEach(change -> {
            JsonNode before = history.fromJson(change.getBeforeJson());
            // Taksit planının vade değişikliği kaydın alanlarını taşımaz.
            if (before.has("date")) {
                first.putIfAbsent(change.getSubjectId(), before);
            }
        });
        return first;
    }

    /** Mağaza adı, gün açma kayıtlarına V125'ten beri yazılıyor. */
    private static void nameBranch(JsonNode snapshot, String branchName) {
        if (snapshot instanceof ObjectNode node && !node.hasNonNull(BRANCH_NAME)) {
            node.put(BRANCH_NAME, branchName);
        }
    }

    private static Set<Long> subjectsOf(List<LedgerHistory> rows, String subjectType) {
        return rows.stream().filter(row -> subjectType.equals(row.getSubjectType())).map(LedgerHistory::getSubjectId)
                .collect(Collectors.toSet());
    }
}
