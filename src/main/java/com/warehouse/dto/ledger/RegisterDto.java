package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/** {@code openingEditable}: soran kişi açılış nakdini ve tarihini şu an değiştirebilir mi. */
public record RegisterDto(Long id, Long branchId, String name, BigDecimal openingCash, LocalDate openingDate,
                          boolean active, boolean openingEditable, Long version) {
}
