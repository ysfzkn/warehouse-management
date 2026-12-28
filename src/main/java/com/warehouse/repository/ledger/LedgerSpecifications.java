package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.util.Collection;
import java.util.Set;

/** Defter sorgularının ortak parçaları. Kimin hangi satırı gördüğü yalnızca burada tanımlıdır. */
public final class LedgerSpecifications {

    private LedgerSpecifications() {
    }

    /**
     * Kişinin gördüğü satırlar. Kasalı satır, kasalarından birinin mağazası görünüyorsa görünür.
     * Banka ödemesi, bağlı bütün satışlar görünüyorsa görünür. Bağlı satışı kalmamış ya da iptal
     * edilmiş ödemeyi yalnızca yönetici görür: hangi mağazalara ait olduğu artık satırdan
     * anlaşılmaz. Kasası olmayan diğer satırlar da yalnızca yöneticiyedir.
     */
    public static Specification<LedgerEntry> visibleTo(Set<Long> branchIds, boolean admin) {
        if (admin) {
            return (entry, query, cb) -> cb.conjunction();
        }
        if (branchIds.isEmpty()) {
            return (entry, query, cb) -> cb.disjunction();
        }
        return (entry, query, cb) -> cb.or(
                branchOf(entry, "register").in(branchIds),
                branchOf(entry, "counterRegister").in(branchIds),
                isFullyVisibleSettlement(entry, query, cb, branchIds));
    }

    public static Specification<LedgerEntry> withIds(Collection<Long> ids) {
        return (entry, query, cb) -> entry.get("id").in(ids);
    }

    /** Parası henüz hesaba geçmemiş kart satışları ve devreden alacaklar. */
    public static Specification<LedgerEntry> pendingInBank() {
        return (entry, query, cb) -> cb.and(
                cb.isNull(entry.get("cancelledAt")),
                cb.isNull(entry.get("settlement")),
                cb.or(cb.equal(entry.get("type"), LedgerEntryType.OPENING_RECEIVABLE),
                        cb.and(cb.equal(entry.get("type"), LedgerEntryType.SALE),
                                cb.equal(entry.get("method"), LedgerPaymentMethod.CARD))));
    }

    private static Predicate isFullyVisibleSettlement(Root<LedgerEntry> entry, CriteriaQuery<?> query,
                                                      CriteriaBuilder cb, Set<Long> branchIds) {
        Subquery<Long> linked = query.subquery(Long.class);
        Root<LedgerEntry> linkedRow = linked.from(LedgerEntry.class);
        linked.select(linkedRow.get("id")).where(cb.equal(linkedRow.get("settlement"), entry));

        // Devreden alacağın kasası yoktur; iç birleştirme onu düşürüp ödemeyi görünür kılardı.
        Subquery<Long> hidden = query.subquery(Long.class);
        Root<LedgerEntry> hiddenRow = hidden.from(LedgerEntry.class);
        Path<Long> branch = branchOf(hiddenRow, "register");
        hidden.select(hiddenRow.get("id")).where(
                cb.equal(hiddenRow.get("settlement"), entry),
                cb.or(cb.isNull(branch), cb.not(branch.in(branchIds))));

        return cb.and(cb.equal(entry.get("type"), LedgerEntryType.BANK_SETTLEMENT),
                cb.isNull(entry.get("cancelledAt")),
                cb.exists(linked), cb.not(cb.exists(hidden)));
    }

    private static Path<Long> branchOf(From<?, LedgerEntry> entry, String register) {
        return entry.join(register, JoinType.LEFT).get("branch").get("id");
    }
}
