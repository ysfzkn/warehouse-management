package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Kasa ekleme ve düzeltme. {@code branchId} yalnızca eklemede okunur (kasa mağaza değiştirmez),
 * {@code version} yalnızca düzeltmede.
 */
public record RegisterRequest(Long branchId, String name, BigDecimal openingCash, LocalDate openingDate,
                              Boolean active, Long version) {
}
