package com.warehouse.repository.ledger;

import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.util.TurkishText;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Set;

import static org.springframework.util.StringUtils.hasText;

/** Defter sorgularının ortak parçaları. Kimin hangi satırı gördüğü yalnızca burada tanımlıdır. */
public final class LedgerSpecifications {

    private static final String TYPE = "type";
    private static final String ENTRY_DATE = "entryDate";
    private static final String REGISTER = "register";
    private static final String COUNTER_REGISTER = "counterRegister";
    private static final String SETTLEMENT = "settlement";
    private static final String CANCELLED_AT = "cancelledAt";
    /** Koşul eklemez. */
    private static final Specification<LedgerEntry> UNRESTRICTED = (entry, query, cb) -> null;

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
                branchOf(entry, REGISTER).in(branchIds),
                branchOf(entry, COUNTER_REGISTER).in(branchIds),
                isFullyVisibleSettlement(entry, query, cb, branchIds));
    }

    public static Specification<LedgerEntry> withIds(Collection<Long> ids) {
        return (entry, query, cb) -> entry.get("id").in(ids);
    }

    public static Specification<LedgerEntry> notCancelled() {
        return (entry, query, cb) -> cb.isNull(entry.get(CANCELLED_AT));
    }

    /**
     * Süzgece uyan satırlar; kimin gördüğüne bakmaz, {@link #visibleTo} ile birlikte kullanılır.
     * Mağaza ve kasa, aktarımın iki yanında da aranır: para giren kasa da hareketi görmelidir.
     */
    public static Specification<LedgerEntry> matching(LedgerFilter filter) {
        return Specification.allOf(
                between(filter.from(), filter.to()),
                filter.branchId() == null ? UNRESTRICTED : ofBranch(filter.branchId()),
                filter.registerId() == null ? UNRESTRICTED : is(filter.registerId(), REGISTER, "id")
                        .or(is(filter.registerId(), COUNTER_REGISTER, "id")),
                is(filter.type(), TYPE),
                is(filter.method(), "method"),
                is(filter.bankId(), "bank", "id"),
                is(filter.categoryId(), "category", "id"),
                is(hasText(filter.createdBy()) ? filter.createdBy() : null, "createdBy"),
                hasText(filter.q()) ? containing(filter.q()) : UNRESTRICTED,
                filter.includeCancelled() ? UNRESTRICTED : notCancelled());
    }

    /** İki uç da dahildir; boş uç sınırsızdır. */
    private static Specification<LedgerEntry> between(LocalDate from, LocalDate to) {
        Specification<LedgerEntry> since = from == null ? UNRESTRICTED
                : (entry, query, cb) -> cb.greaterThanOrEqualTo(entry.get(ENTRY_DATE), from);
        return since.and(to == null ? UNRESTRICTED
                : (entry, query, cb) -> cb.lessThanOrEqualTo(entry.get(ENTRY_DATE), to));
    }

    private static Specification<LedgerEntry> ofBranch(Long branchId) {
        return (entry, query, cb) -> cb.or(cb.equal(branchOf(entry, REGISTER), branchId),
                cb.equal(branchOf(entry, COUNTER_REGISTER), branchId));
    }

    /** Boş değer süzmez. */
    private static Specification<LedgerEntry> is(Object value, String... path) {
        return value == null ? UNRESTRICTED : (entry, query, cb) -> {
            Path<?> attribute = entry;
            for (String name : path) {
                attribute = attribute.get(name);
            }
            return cb.equal(attribute, value);
        };
    }

    /**
     * Aranan metin de sütun gibi yalnızca a-z, 0-9 ve boşluğa indirilir; joker karakter kalmaz.
     * Geriye bir şey kalmıyorsa ("%") hiçbir kayıtta yoktur.
     */
    private static Specification<LedgerEntry> containing(String text) {
        String pattern = TurkishText.searchPattern(text);
        return (entry, query, cb) -> pattern == null ? cb.disjunction() : cb.like(entry.get("searchText"), pattern);
    }

    /** Parası henüz hesaba geçmemiş kart satışları ve devreden alacaklar. */
    public static Specification<LedgerEntry> pendingInBank() {
        return (entry, query, cb) -> cb.and(
                cb.isNull(entry.get(CANCELLED_AT)),
                cb.isNull(entry.get(SETTLEMENT)),
                cb.or(cb.equal(entry.get(TYPE), LedgerEntryType.OPENING_RECEIVABLE),
                        cb.and(cb.equal(entry.get(TYPE), LedgerEntryType.SALE),
                                cb.equal(entry.get("method"), LedgerPaymentMethod.CARD))));
    }

    private static Predicate isFullyVisibleSettlement(Root<LedgerEntry> entry, CriteriaQuery<?> query,
                                                      CriteriaBuilder cb, Set<Long> branchIds) {
        Subquery<Long> linked = query.subquery(Long.class);
        Root<LedgerEntry> linkedRow = linked.from(LedgerEntry.class);
        linked.select(linkedRow.get("id")).where(cb.equal(linkedRow.get(SETTLEMENT), entry));

        // Devreden alacağın kasası yoktur; iç birleştirme onu düşürüp ödemeyi görünür kılardı.
        Subquery<Long> hidden = query.subquery(Long.class);
        Root<LedgerEntry> hiddenRow = hidden.from(LedgerEntry.class);
        Path<Long> branch = branchOf(hiddenRow, REGISTER);
        hidden.select(hiddenRow.get("id")).where(
                cb.equal(hiddenRow.get(SETTLEMENT), entry),
                cb.or(cb.isNull(branch), cb.not(branch.in(branchIds))));

        return cb.and(cb.equal(entry.get(TYPE), LedgerEntryType.BANK_SETTLEMENT),
                cb.isNull(entry.get(CANCELLED_AT)),
                cb.exists(linked), cb.not(cb.exists(hidden)));
    }

    private static Path<Long> branchOf(From<?, LedgerEntry> entry, String register) {
        return entry.join(register, JoinType.LEFT).get("branch").get("id");
    }
}
