package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Hareket girişi. Hangi alanların dolu olacağını tür belirler.
 *
 * @param requestId istemcinin ürettiği kimlik; aynı kimlikle ikinci gönderim yeni kayıt açmaz
 * @param version   yalnızca düzeltmede kullanılır
 * @param planId      yalnızca tahsilatta: taksit ödemesiyse paranın sayılacağı plan
 * @param instalments peşinat dışındaki taksitler, vade sırasıyla; yalnızca plan girilirken
 * @param branchId    kart, havale ve hesap hareketinde mağaza; bunlarda kasa yoktur. Eski ekranın
 *                    gönderdiği kasa da kabul edilir, yalnızca mağazası alınır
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
        Long version,
        Long counterBankId,
        String customerName,
        String customerPhone,
        BigDecimal expectedCommission,
        Long planId,
        DownPayment downPayment,
        List<InstalmentRequest> instalments,
        Long branchId) {

    /** Taksitli satışla birlikte alınan para; satışın kasasına ve gününe yazılır. */
    public record DownPayment(BigDecimal amount, LedgerPaymentMethod method, Long bankId,
                              BigDecimal expectedCommission) {
    }
}
