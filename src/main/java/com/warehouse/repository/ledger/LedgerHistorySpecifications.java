package com.warehouse.repository.ledger;

import com.warehouse.dto.ledger.LedgerAuditFilter;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.entity.ledger.LedgerHistory;
import com.warehouse.enums.ledger.LedgerEntryType;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** "İşlem kayıtları" ekranının okuduğu geçmiş satırları. */
public final class LedgerHistorySpecifications {

    private static final String CHANGED_AT = "changedAt";
    private static final String SUBJECT_TYPE = "subjectType";
    private static final String SUBJECT_ID = "subjectId";
    /** Kasa farkının değişmesi gün kapanışının satırında yazar; ikinci kez gösterilmez. */
    private static final Set<LedgerEntryType> TOLD_BY_CLOSING =
            Set.of(LedgerEntryType.COUNT_SURPLUS, LedgerEntryType.COUNT_SHORTAGE);

    private LedgerHistorySpecifications() {
    }

    /**
     * Süzgece uyan hareket ve gün kapanışı işlemleri. Kasa tanımları ve yetkiler burada yoktur.
     *
     * @param branchIds kişinin yönettiği mağazalar; kaydın şimdiki mağazasına bakılır
     * @param admin     yönetici mağazası olmayan kayıtları da görür
     */
    public static Specification<LedgerHistory> matching(LedgerAuditFilter filter, Set<Long> branchIds,
                                                        boolean admin) {
        return (history, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            Predicate ofEntry = ofSubject(history, cb, "ENTRY", entries(filter, branchIds, admin, query, cb));
            all.add(filter.type() != null ? ofEntry : cb.or(ofEntry,
                    ofSubject(history, cb, "CLOSING", closings(filter, branchIds, admin, query, cb))));
            if (filter.from() != null) {
                all.add(cb.greaterThanOrEqualTo(history.get(CHANGED_AT), filter.from().atStartOfDay()));
            }
            if (filter.to() != null) {
                all.add(cb.lessThan(history.get(CHANGED_AT), filter.to().plusDays(1).atStartOfDay()));
            }
            if (hasText(filter.action())) {
                all.add(cb.equal(history.get("action"), filter.action()));
            }
            if (hasText(filter.changedBy())) {
                all.add(cb.equal(history.get("changedBy"), filter.changedBy()));
            }
            if (hasText(filter.q())) {
                all.add(containing(filter.q(), branchIds, history, query, cb));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    private static Predicate ofSubject(Root<LedgerHistory> history, CriteriaBuilder cb, String type,
                                       Subquery<Long> ids) {
        return cb.and(cb.equal(history.get(SUBJECT_TYPE), type), history.get(SUBJECT_ID).in(ids));
    }

    private static Subquery<Long> entries(LedgerAuditFilter filter, Set<Long> branchIds, boolean admin,
                                          CriteriaQuery<?> query, CriteriaBuilder cb) {
        Specification<LedgerEntry> wanted = LedgerSpecifications.visibleTo(branchIds, admin)
                .and((entry, outer, builder) -> builder.not(entry.get("type").in(TOLD_BY_CLOSING)));
        if (filter.type() != null) {
            wanted = wanted.and((entry, outer, builder) -> builder.equal(entry.get("type"), filter.type()));
        }
        if (filter.branchId() != null) {
            wanted = wanted.and(LedgerSpecifications.ofBranch(filter.branchId()));
        }
        return ids(wanted, query, cb);
    }

    private static Subquery<Long> closings(LedgerAuditFilter filter, Set<Long> branchIds, boolean admin,
                                           CriteriaQuery<?> query, CriteriaBuilder cb) {
        Subquery<Long> ids = query.subquery(Long.class);
        Root<DayClosing> closing = ids.from(DayClosing.class);
        Path<Long> branch = closing.get("register").get("branch").get("id");
        Predicate visible = admin ? cb.conjunction() : branch.in(branchIds);
        return ids.select(closing.get("id")).where(filter.branchId() == null ? visible
                : cb.and(visible, cb.equal(branch, filter.branchId())));
    }

    private static Predicate containing(String text, Set<Long> branchIds, Root<LedgerHistory> history,
                                        CriteriaQuery<?> query, CriteriaBuilder cb) {
        return cb.or(LedgerSpecifications.plainContains(history.get("reason"), text, cb),
                ofSubject(history, cb, "ENTRY", ids(LedgerSpecifications.containing(text, branchIds), query, cb)));
    }

    private static Subquery<Long> ids(Specification<LedgerEntry> wanted, CriteriaQuery<?> query,
                                      CriteriaBuilder cb) {
        Subquery<Long> ids = query.subquery(Long.class);
        Root<LedgerEntry> entry = ids.from(LedgerEntry.class);
        return ids.select(entry.get("id")).where(wanted.toPredicate(entry, query, cb));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
