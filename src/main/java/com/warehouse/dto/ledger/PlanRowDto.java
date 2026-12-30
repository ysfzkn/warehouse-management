package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Bir taksit planının özeti.
 *
 * @param instalmentCount peşinat dışındaki taksit sayısı; {@code paidCount} da peşinatı saymaz
 * @param nextDueDate     tamamı ödenmemiş en eski vade; plan kapandıysa boş
 * @param nextDueAmount   o taksitin kalanı
 * @param overdueDays     en eski gecikmiş vadeden bugüne geçen gün; gecikme yoksa sıfır
 */
public record PlanRowDto(
        Long planId,
        LedgerEntryType type,
        LocalDate date,
        String customerName,
        String customerPhone,
        String description,
        Long branchId,
        String branchName,
        BigDecimal total,
        BigDecimal collected,
        BigDecimal remaining,
        int instalmentCount,
        int paidCount,
        LocalDate nextDueDate,
        BigDecimal nextDueAmount,
        BigDecimal overdueAmount,
        long overdueDays) {
}
