package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Bir plan, taksitleri ve tahsilatları.
 *
 * @param instalments vade sırasıyla; {@code seq} 0 peşinattır
 * @param collections eskiden yeniye, isteyen kişinin gördükleri; görmediği tahsilat da
 *                    {@code row.collected} içindedir
 */
public record PlanDetailDto(LedgerEntryDto entry, PlanRowDto row, List<InstalmentDto> instalments,
                            List<LedgerEntryDto> collections, boolean collectable, boolean reschedulable) {

    /** @param paid tahsilatların en eski vadeden başlayarak bu taksite düşen kısmı */
    public record InstalmentDto(int seq, LocalDate dueDate, BigDecimal amount, BigDecimal paid, State state) {
    }

    /** Vadesi geçmiş taksit kısmen ödenmiş olsa da {@code OVERDUE} sayılır. */
    public enum State { PAID, PARTIAL, OVERDUE, WAITING }
}
