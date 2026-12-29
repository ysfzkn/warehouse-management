package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Gün sonu sayımı.
 *
 * @param counted  kasada sayılan nakit
 * @param expected ekranda görülen, kasada olması gereken nakit; arada değiştiyse istek reddedilir
 */
public record DayClosingRequest(Long registerId, LocalDate date, BigDecimal counted, BigDecimal expected) {
}
