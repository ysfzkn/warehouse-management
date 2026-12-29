package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Hareket girişi. Hangi alanların dolu olacağını tür belirler.
 *
 * @param requestId istemcinin ürettiği kimlik; aynı kimlikle ikinci gönderim yeni kayıt açmaz
 * @param version   yalnızca düzeltmede kullanılır
 */
public record LedgerEntryRequest(
        UUID requestId,
        LedgerEntryType type,
        LocalDate date,
        BigDecimal amount,
        LedgerPaymentMethod method,
        Long registerId,
        Long counterRegisterId,
        Long bankId,
        Long categoryId,
        String description,
        Long version) {
}
