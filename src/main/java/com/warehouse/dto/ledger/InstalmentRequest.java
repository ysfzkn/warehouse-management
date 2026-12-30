package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Planın bir taksiti; sırası listedeki yeridir. */
public record InstalmentRequest(LocalDate dueDate, BigDecimal amount) {
}
