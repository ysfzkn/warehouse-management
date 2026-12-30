package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Banka.
 *
 * @param commissionRate kart kesintisinin yüzdesi
 * @param openingBalance başlangıç bakiyesi; {@code openingDate} gibi, yönetici değilse boş
 */
public record BankDto(Long id, String name, boolean active, String iban, BigDecimal commissionRate,
                      BigDecimal openingBalance, LocalDate openingDate) {
}
