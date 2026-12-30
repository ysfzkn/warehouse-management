package com.warehouse.dto.ledger;

import java.math.BigDecimal;

/**
 * Görünen bütün planların toplamı; durum ve arama süzgecine bağlı değildir.
 *
 * @param dueThisMonth vadesi içinde bulunulan ayda olan taksitlerin kalanı
 */
public record PlanTotalsDto(BigDecimal receivable, BigDecimal overdue, BigDecimal dueThisMonth, long openCount,
                            long overdueCount) {
}
