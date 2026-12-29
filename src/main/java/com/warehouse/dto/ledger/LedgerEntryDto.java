package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Defterdeki bir satırın ekrana giden hâli.
 *
 * @param editable   isteyen kişi bu kaydı düzeltebilir ve iptal edebilir
 * @param lockReason düzeltemiyorsa sebebi; düzeltebiliyorsa boş
 */
public record LedgerEntryDto(
        Long id,
        LedgerEntryType type,
        LedgerPaymentMethod method,
        LocalDate date,
        LocalDateTime createdAt,
        BigDecimal amount,
        Long branchId,
        String branchName,
        Long registerId,
        String registerName,
        Long counterRegisterId,
        String counterRegisterName,
        Long bankId,
        String bankName,
        Long categoryId,
        String categoryName,
        String description,
        boolean settled,
        Long settlementId,
        BigDecimal commission,
        BigDecimal refundDeducted,
        String createdBy,
        LocalDateTime cancelledAt,
        String cancelledBy,
        String cancelReason,
        boolean editable,
        String lockReason,
        Long version) {
}
