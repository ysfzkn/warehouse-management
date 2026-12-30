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
 *
 * @param customerName       tahsilatta planın müşterisi; plan isteyen kişiye görünmüyorsa boş
 * @param expectedCommission kartta beklenen kesinti; girilmediyse boş
 * @param planId             tahsilatta planın, planda kendi kimliği; yoksa ya da plan görünmüyorsa boş
 * @param dayClosed          nakdi, günü kapanmış bir kasanın sayımına girmiş; düzeltilirse gün sonu farkı
 *                           yeniden hesaplanır
 * @param checkable          isteyen kişi kontrol işaretini koyabilir ve kaldırabilir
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
        Long version,
        Long counterBankId,
        String counterBankName,
        String customerName,
        String customerPhone,
        BigDecimal expectedCommission,
        Long planId,
        LocalDateTime checkedAt,
        String checkedBy,
        boolean checkable,
        boolean dayClosed) {
}
