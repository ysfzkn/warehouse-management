package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Bir kasanın gün kapanışı.
 *
 * @param difference sayılan eksi beklenen; açıkta eksidir
 * @param reopenable isteyen kişi bu kapanışı geri açabilir: kapanış açılmamış, kasanın geçerli en
 *                   son kapanışı ve kişinin o mağazada yönetme yetkisi var
 */
public record DayClosingDto(
        Long id,
        Long registerId,
        LocalDate date,
        BigDecimal expected,
        BigDecimal counted,
        BigDecimal difference,
        String closedBy,
        LocalDateTime closedAt,
        boolean reopenable) {
}
