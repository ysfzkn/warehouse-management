package com.warehouse.repository.ledger;

import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.entity.Customer;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.util.TurkishText;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.springframework.util.StringUtils.hasText;

/** Defter sorgularının ortak parçaları. Kimin hangi satırı gördüğü yalnızca burada tanımlıdır. */
public final class LedgerSpecifications {

    private static final String TYPE = "type";
    private static final String ENTRY_DATE = "entryDate";
    private static final String REGISTER = "register";
    private static final String BRANCH = "branch";
    private static final String COUNTER_REGISTER = "counterRegister";
    private static final String SETTLEMENT = "settlement";
    private static final String CANCELLED_AT = "cancelledAt";
    private static final String METHOD = "method";
    private static final String BANK = "bank";
    private static final String COUNTER_BANK = "counterBank";
    private static final String SEARCH_TEXT = "searchText";
    private static final String CUSTOMER_NAME = "customerName";
    private static final Set<LedgerEntryType> ACCOUNT_IN = EnumSet.of(LedgerEntryType.BANK_SETTLEMENT,
            LedgerEntryType.BANK_DEPOSIT, LedgerEntryType.BANK_IN);
    private static final Set<LedgerEntryType> ACCOUNT_OUT = EnumSet.of(LedgerEntryType.BANK_OUT,
            LedgerEntryType.BANK_TRANSFER);
    /** {@link TurkishText#normalize} ile aynı karşılıklar, sırayla. */
    private static final String TURKISH_LETTERS = "IİıÎîŞşĞğÜüÛûÖöÇçÂâ";
    private static final String PLAIN_LETTERS = "iiiiissgguuuuooccaa";
    private static final List<String> PHONE_SEPARATORS = List.of(" ", "(", ")", "+", "-", ".", "/");
    private static final int MIN_PHONE_DIGITS = 3;
    /** {@link TurkishText#normalizeForSearch} bu kadar rakamı olan metnin yalnız rakamlarını da yazar. */
    private static final int MIN_COMPACT_DIGITS = 7;
    /** Koşul eklemez. */
    private static final Specification<LedgerEntry> UNRESTRICTED = (entry, query, cb) -> null;

    private LedgerSpecifications() {
    }

    /**
     * Kişinin gördüğü satırlar. Mağazası olan satır, mağazalarından biri görünüyorsa görünür.
     * Banka ödemesi, bağlı bütün satışlar görünüyorsa görünür. Bağlı satışı kalmamış ya da iptal
     * edilmiş ödemeyi yalnızca yönetici görür: hangi mağazalara ait olduğu artık satırdan
     * anlaşılmaz. Mağazası olmayan diğer satırlar da yalnızca yöneticiyedir.
     */
    public static Specification<LedgerEntry> visibleTo(Set<Long> branchIds, boolean admin) {
        if (admin) {
            return (entry, query, cb) -> cb.conjunction();
        }
        if (branchIds.isEmpty()) {
            return (entry, query, cb) -> cb.disjunction();
        }
        return (entry, query, cb) -> cb.or(
                ownerBranchOf(entry, cb).in(branchIds),
                counterBranchOf(entry).in(branchIds),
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
     *
     * @param branchIds isteyen kişinin gördüğü mağazalar; metin araması, tahsilatı yalnızca bu
     *                  mağazalardaki planların müşterisiyle eşleştirir
     */
    public static Specification<LedgerEntry> matching(LedgerFilter filter, Set<Long> branchIds) {
        return Specification.allOf(
                between(filter.from(), filter.to()),
                filter.branchId() == null ? UNRESTRICTED : ofBranch(filter.branchId()),
                filter.registerId() == null ? UNRESTRICTED : is(filter.registerId(), REGISTER, "id")
                        .and(usingRegister()).or(is(filter.registerId(), COUNTER_REGISTER, "id")),
                is(filter.type(), TYPE),
                is(filter.method(), METHOD),
                filter.bankId() == null ? UNRESTRICTED : is(filter.bankId(), BANK, "id")
                        .or(is(filter.bankId(), COUNTER_BANK, "id")),
                is(filter.categoryId(), "category", "id"),
                is(hasText(filter.createdBy()) ? filter.createdBy() : null, "createdBy"),
                hasText(filter.q()) ? containing(filter.q(), branchIds) : UNRESTRICTED,
                filter.unchecked() ? notCancelled().and(unchecked()) : UNRESTRICTED,
                filter.includeCancelled() ? UNRESTRICTED : notCancelled());
    }

    /** İki uç da dahildir; boş uç sınırsızdır. */
    private static Specification<LedgerEntry> between(LocalDate from, LocalDate to) {
        Specification<LedgerEntry> since = from == null ? UNRESTRICTED
                : (entry, query, cb) -> cb.greaterThanOrEqualTo(entry.get(ENTRY_DATE), from);
        return since.and(to == null ? UNRESTRICTED
                : (entry, query, cb) -> cb.lessThanOrEqualTo(entry.get(ENTRY_DATE), to));
    }

    static Specification<LedgerEntry> ofBranch(Long branchId) {
        return (entry, query, cb) -> cb.or(cb.equal(ownerBranchOf(entry, cb), branchId),
                cb.equal(counterBranchOf(entry), branchId));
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
     *
     * <p>Tahsilatın müşterisi kendi satırında değil planındadır. Planı görünmeyen tahsilat onunla
     * bulunmaz; yoksa arama, satırda gizlenen adı ele verirdi.</p>
     */
    static Specification<LedgerEntry> containing(String text, Set<Long> branchIds) {
        List<String> patterns = searchPatterns(text);
        return (entry, query, cb) -> {
            Predicate own = matchesAny(entry, patterns, cb);
            if (branchIds.isEmpty()) {
                return own;
            }
            Subquery<Long> plans = query.subquery(Long.class);
            Root<LedgerEntry> plan = plans.from(LedgerEntry.class);
            plans.select(plan.get("id")).where(matchesAny(plan, patterns, cb),
                    ownerBranchOf(plan, cb).in(branchIds));
            return cb.or(own, entry.get("plan").get("id").in(plans));
        };
    }

    /** Desen yoksa hiçbir kayda uymaz. */
    private static Predicate matchesAny(Root<LedgerEntry> entry, List<String> patterns, CriteriaBuilder cb) {
        return cb.or(patterns.stream().map(pattern -> cb.like(entry.get(SEARCH_TEXT), pattern))
                .toArray(Predicate[]::new));
    }

    /**
     * Arama metninde aranacak desenler; aranacak bir şey yoksa boş. Telefon, kaydedildiğinden başka
     * aralıklarla ya da ülke koduyla yazılmış olabilir; yalnız rakamlarıyla da aranır.
     */
    static List<String> searchPatterns(String text) {
        String pattern = TurkishText.searchPattern(text);
        if (pattern == null) {
            return List.of();
        }
        String normalized = TurkishText.normalize(text);
        String digits = phoneDigits(text);
        boolean isPhone = normalized.matches("[0-9 ]+") && digits.length() >= MIN_PHONE_DIGITS
                && normalized.replace(" ", "").length() >= MIN_COMPACT_DIGITS;
        return isPhone ? List.of(pattern, "%" + digits + "%") : List.of(pattern);
    }

    /** "0532", "+90 532" ve "532" aynı numaradır; baştaki sıfır ve ülke kodu atılır. */
    private static String phoneDigits(String text) {
        String digits = text.replaceAll("\\D", "").replaceFirst("^0+", "");
        String national = digits.replaceFirst("^900*", "");
        return national.length() < MIN_PHONE_DIGITS ? digits : national;
    }

    private static Expression<String> digitsOf(Expression<String> phone, CriteriaBuilder cb) {
        Expression<String> digits = phone;
        for (String separator : PHONE_SEPARATORS) {
            digits = cb.function("replace", String.class, digits, cb.literal(separator), cb.literal(""));
        }
        return digits;
    }

    private static Specification<LedgerEntry> unchecked() {
        return (entry, query, cb) -> cb.isNull(entry.get("checkedAt"));
    }

    /** Hesaba giren para. Kartla satış burada değildir; parası banka ödemesiyle girer. */
    public static Specification<LedgerEntry> intoAccount(Long bankId) {
        return (entry, query, cb) -> cb.and(cb.isNull(entry.get(CANCELLED_AT)), cb.or(
                cb.and(cb.equal(entry.get(BANK).get("id"), bankId), cb.or(
                        entry.get(TYPE).in(ACCOUNT_IN),
                        cb.and(entry.get(TYPE).in(LedgerEntryType.SALE, LedgerEntryType.INSTALMENT_COLLECTION),
                                cb.equal(entry.get(METHOD), LedgerPaymentMethod.TRANSFER)))),
                cb.equal(entry.get(COUNTER_BANK).get("id"), bankId)));
    }

    /** Hesaptan çıkan para. Kartla gider burada değildir; kart borcu ödenince çıkar. */
    public static Specification<LedgerEntry> outOfAccount(Long bankId) {
        return (entry, query, cb) -> cb.and(cb.isNull(entry.get(CANCELLED_AT)),
                cb.equal(entry.get(BANK).get("id"), bankId), cb.or(
                        entry.get(TYPE).in(ACCOUNT_OUT),
                        cb.and(cb.equal(entry.get(TYPE), LedgerEntryType.EXPENSE),
                                entry.get(METHOD).in(LedgerPaymentMethod.TRANSFER, LedgerPaymentMethod.BANK))));
    }

    /**
     * Müşterisinin adı ya da telefonu aranan metni içeren satırlar. Kaydın arama metnine bakılmaz;
     * orada açıklama ve giren kişi de vardır.
     */
    public static Specification<LedgerEntry> customerContaining(String text) {
        return (entry, query, cb) -> cb.and(cb.isNotNull(entry.get(CUSTOMER_NAME)),
                nameOrPhoneContains(entry.get(CUSTOMER_NAME), entry.get("customerPhone"), text, cb));
    }

    /** Adı ya da telefonu aranan metni içeren kayıtlı müşteriler. Kimliği silinmiş hesap önerilmez. */
    public static Specification<Customer> registeredCustomerContaining(String text) {
        return (customer, query, cb) -> cb.and(cb.isNull(customer.get("anonymizedAt")),
                nameOrPhoneContains(
                        cb.concat(cb.concat(customer.get("firstName"), " "), customer.<String>get("lastName")),
                        customer.get("phone"), text, cb));
    }

    /** Arama için sadeleştirilmeden saklanan metinde arar; Türkçe harf ve büyük küçük ayrımı yoktur. */
    static Predicate plainContains(Expression<String> column, String text, CriteriaBuilder cb) {
        String pattern = TurkishText.searchPattern(text);
        return pattern == null ? cb.disjunction()
                : cb.like(cb.lower(cb.function("translate", String.class, column,
                        cb.literal(TURKISH_LETTERS), cb.literal(PLAIN_LETTERS))), pattern);
    }

    private static Predicate nameOrPhoneContains(Expression<String> name, Expression<String> phone, String text,
                                                 CriteriaBuilder cb) {
        String digits = phoneDigits(text);
        Predicate byName = plainContains(name, text, cb);
        Predicate byPhone = digits.length() < MIN_PHONE_DIGITS ? cb.disjunction()
                : cb.like(digitsOf(phone, cb), "%" + digits + "%");
        return cb.or(byName, byPhone);
    }

    /** Parası henüz hesaba geçmemiş kart satışları, kartla tahsilatlar ve devreden alacaklar. */
    public static Specification<LedgerEntry> pendingInBank() {
        return (entry, query, cb) -> cb.and(
                cb.isNull(entry.get(CANCELLED_AT)),
                cb.isNull(entry.get(SETTLEMENT)),
                cb.or(cb.equal(entry.get(TYPE), LedgerEntryType.OPENING_RECEIVABLE),
                        cb.and(entry.get(TYPE).in(LedgerEntryType.SALE, LedgerEntryType.INSTALMENT_COLLECTION),
                                cb.equal(entry.get(METHOD), LedgerPaymentMethod.CARD))));
    }

    private static Predicate isFullyVisibleSettlement(Root<LedgerEntry> entry, CriteriaQuery<?> query,
                                                      CriteriaBuilder cb, Set<Long> branchIds) {
        Subquery<Long> linked = query.subquery(Long.class);
        Root<LedgerEntry> linkedRow = linked.from(LedgerEntry.class);
        linked.select(linkedRow.get("id")).where(cb.equal(linkedRow.get(SETTLEMENT), entry));

        // Devreden alacağın kasası yoktur; iç birleştirme onu düşürüp ödemeyi görünür kılardı.
        Subquery<Long> hidden = query.subquery(Long.class);
        Root<LedgerEntry> hiddenRow = hidden.from(LedgerEntry.class);
        Expression<Long> branch = ownerBranchOf(hiddenRow, cb);
        hidden.select(hiddenRow.get("id")).where(
                cb.equal(hiddenRow.get(SETTLEMENT), entry),
                cb.or(cb.isNull(branch), cb.not(branch.in(branchIds))));

        return cb.and(cb.equal(entry.get(TYPE), LedgerEntryType.BANK_SETTLEMENT),
                cb.isNull(entry.get(CANCELLED_AT)),
                cb.exists(linked), cb.not(cb.exists(hidden)));
    }

    /** {@link LedgerEntry#ownerBranch()} ile aynı. */
    private static Expression<Long> ownerBranchOf(From<?, LedgerEntry> entry, CriteriaBuilder cb) {
        return cb.coalesce(entry.join(REGISTER, JoinType.LEFT).get(BRANCH).<Long>get("id"),
                entry.get(BRANCH).<Long>get("id"));
    }

    private static Expression<Long> counterBranchOf(From<?, LedgerEntry> entry) {
        return entry.join(COUNTER_REGISTER, JoinType.LEFT).get(BRANCH).get("id");
    }

    /** {@link LedgerEntry#usesRegister()} ile aynı; eskiden kasayla girilmiş kart ve havaleyi ayıklar. */
    private static Specification<LedgerEntry> usingRegister() {
        return (entry, query, cb) -> cb.and(
                cb.not(entry.get(TYPE).in(LedgerEntryType.BANK_IN, LedgerEntryType.BANK_OUT)),
                cb.or(cb.isNull(entry.get(METHOD)), cb.not(entry.get(METHOD)
                        .in(LedgerPaymentMethod.CARD, LedgerPaymentMethod.TRANSFER,
                                LedgerPaymentMethod.BANK))));
    }
}
