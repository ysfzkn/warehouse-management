package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Bankanın yatırdığı toplu ödeme.
 *
 * @param requestId      istemcinin ürettiği kimlik; aynı kimlikle ikinci gönderim yeni ödeme açmaz
 * @param date           paranın yattığı gün
 * @param netAmount      hesaba geçen; sıfır olabilir
 * @param refundDeducted bankanın ödemeden düştüğü iade; yoksa sıfır gönderilir
 * @param expectedGross  ekranda görünen seçim toplamı; satışlar bu arada değiştiyse istek reddedilir
 * @param entryIds       ödemenin kapattığı satışlar ve devreden alacaklar
 */
public record SettlementRequest(
        UUID requestId,
        Long bankId,
        LocalDate date,
        BigDecimal netAmount,
        BigDecimal refundDeducted,
        BigDecimal expectedGross,
        List<Long> entryIds) {
}
