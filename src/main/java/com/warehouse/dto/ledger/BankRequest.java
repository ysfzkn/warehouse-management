package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Banka ekleme ve düzeltme. Bütün alanlar yazılır, boş gelen silinir; tek istisna {@code active}
 * boşsa değişmez.
 */
public record BankRequest(String name, Boolean active, String iban, BigDecimal commissionRate,
                          BigDecimal openingBalance, LocalDate openingDate) {
}
