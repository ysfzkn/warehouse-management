package com.warehouse.repository.ledger;

import com.warehouse.enums.ledger.InstalmentPlanState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Taksit planlarının kalan ve geciken parası, veritabanında. Kalan saklanmaz: tahsilatların
 * toplamı en eski vadeden başlayarak düşülür. Plan başına satır okumadan süzebilmek ve
 * sıralayabilmek için hesap SQL'dedir.
 */
@Repository
public class InstalmentPlanQueries {

    /** "Yaklaşan" sayılan gün sayısı. */
    private static final int SOON_DAYS = 7;
    /** Arama metni yalnızca a-z, 0-9 ve boşluktur; bu desen hiçbir plana uymaz. */
    private static final String MATCHES_NOTHING = "#";

    /**
     * Görünen mağazaların iptal edilmemiş planları, kalanlarıyla. {@code open_through}, o vadeye
     * kadar ödenmesi gerekenin ödenmemiş kısmıdır; taksitin kendi kalanı bunu ve kendi tutarını
     * aşamaz. {@code WITH} yerine iç içe sorgu: test veritabanı {@code WITH} içindeki
     * parametreleri yanlış bağlıyor.
     */
    private static final String SUMMARY = """
             FROM (
              SELECT e.id, e.entry_date, e.search_text, MIN(u.due_date) AS next_due,
                COALESCE(SUM(u.rest), 0) AS remaining,
                COALESCE(SUM(CASE WHEN u.due_date < :today THEN u.rest END), 0) AS overdue,
                COALESCE(SUM(CASE WHEN u.due_date = :today THEN u.rest END), 0) AS due_today,
                COALESCE(SUM(CASE WHEN u.due_date BETWEEN :monthStart AND :monthEnd THEN u.rest END), 0) AS due_month
              FROM ledger_entries e
                JOIN cash_registers r ON r.id = e.register_id
                LEFT JOIN (
                  SELECT o.plan_id, o.due_date, LEAST(o.amount, o.open_through) AS rest
                  FROM (
                    SELECT i.plan_id, i.due_date, i.amount,
                      SUM(i.amount) OVER (PARTITION BY i.plan_id ORDER BY i.seq) - COALESCE(c.collected, 0)
                        AS open_through
                    FROM ledger_instalments i
                      LEFT JOIN (
                        SELECT plan_id, SUM(amount) AS collected FROM ledger_entries
                        WHERE plan_id IS NOT NULL AND cancelled_at IS NULL GROUP BY plan_id
                      ) c ON c.plan_id = i.plan_id
                  ) o
                  WHERE o.open_through > 0
                ) u ON u.plan_id = e.id
              WHERE e.cancelled_at IS NULL AND r.branch_id IN (:branchIds)
                AND (e.type = 'OPENING_INSTALMENT' OR (e.type = 'SALE' AND e.method = 'INSTALMENT'))
              GROUP BY e.id, e.entry_date, e.search_text
            ) summary
            """;
    private static final String TOTALS = """
            SELECT COALESCE(SUM(remaining), 0) AS receivable, COALESCE(SUM(overdue), 0) AS overdue,
              COALESCE(SUM(due_today), 0) AS due_today, COALESCE(SUM(due_month), 0) AS due_month,
              COUNT(CASE WHEN remaining > 0 THEN 1 END) AS open_count,
              COUNT(CASE WHEN overdue > 0 THEN 1 END) AS overdue_count,
              COUNT(CASE WHEN due_today > 0 THEN 1 END) AS today_count
            """;
    /** Açık planlar sıradaki vadeye göre, kapananlar en yenisi başta olarak sonda. */
    private static final String ORDER = """
             ORDER BY CASE WHEN next_due IS NULL THEN 1 ELSE 0 END, next_due, entry_date DESC, id DESC
            """;

    private final EntityManager entityManager;

    public InstalmentPlanQueries(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public Totals totals(Set<Long> branchIds, LocalDate today) {
        if (branchIds.isEmpty()) {
            return new Totals(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, 0);
        }
        Tuple row = (Tuple) bind(entityManager.createNativeQuery(TOTALS + SUMMARY, Tuple.class), branchIds, today)
                .getSingleResult();
        return new Totals(amount(row, "receivable"), amount(row, "overdue"), amount(row, "due_today"),
                amount(row, "due_month"), count(row, "open_count"), count(row, "overdue_count"),
                count(row, "today_count"));
    }

    /** İstenen sayfadaki planların kimlikleri, gösterilecekleri sırayla. */
    public PlanPage page(Set<Long> branchIds, LocalDate today, InstalmentPlanState state, String search,
                         int page, int size) {
        if (branchIds.isEmpty()) {
            return new PlanPage(List.of(), 0);
        }
        boolean searching = search != null && !search.isBlank();
        List<String> patterns = searching ? LedgerSpecifications.searchPatterns(search) : List.of();
        String from = SUMMARY + " WHERE " + condition(state)
                + (searching ? " AND (search_text LIKE :pattern OR search_text LIKE :otherPattern)" : "");
        Query ids = entityManager.createNativeQuery("SELECT id" + from + ORDER);
        Query count = entityManager.createNativeQuery("SELECT COUNT(*)" + from);
        for (Query query : List.of(ids, count)) {
            bind(query, branchIds, today);
            if (searching) {
                query.setParameter("pattern", patterns.isEmpty() ? MATCHES_NOTHING : patterns.getFirst());
                query.setParameter("otherPattern", patterns.isEmpty() ? MATCHES_NOTHING : patterns.getLast());
            }
            if (state == InstalmentPlanState.DUE) {
                query.setParameter("soon", today.plusDays(SOON_DAYS));
            }
        }
        List<?> found = ids.setFirstResult((int) Math.min((long) page * size, Integer.MAX_VALUE)).setMaxResults(size).getResultList();
        return new PlanPage(found.stream().map(id -> ((Number) id).longValue()).toList(),
                ((Number) count.getSingleResult()).longValue());
    }

    private static String condition(InstalmentPlanState state) {
        return switch (state) {
            case OVERDUE -> "overdue > 0";
            case DUE -> "next_due <= :soon";
            case OPEN -> "remaining > 0";
            case CLOSED -> "remaining = 0";
            case ALL -> "1 = 1";
        };
    }

    private static Query bind(Query query, Set<Long> branchIds, LocalDate today) {
        return query.setParameter("branchIds", branchIds)
                .setParameter("today", today)
                .setParameter("monthStart", today.withDayOfMonth(1))
                .setParameter("monthEnd", today.withDayOfMonth(today.lengthOfMonth()));
    }

    private static BigDecimal amount(Tuple row, String column) {
        return new BigDecimal(row.get(column).toString());
    }

    private static long count(Tuple row, String column) {
        return ((Number) row.get(column)).longValue();
    }

    /** Sayılar plan sayısıdır. */
    public record Totals(BigDecimal receivable, BigDecimal overdue, BigDecimal dueToday, BigDecimal dueThisMonth,
                         long openCount, long overdueCount, long todayCount) {
    }

    public record PlanPage(List<Long> ids, long total) {
    }
}
