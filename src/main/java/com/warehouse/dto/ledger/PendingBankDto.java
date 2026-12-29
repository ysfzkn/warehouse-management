package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.util.List;

/** Bir bankada bekleyen para; isteyen kişinin gördüğü satışlardan, eskiden yeniye. */
public record PendingBankDto(Long bankId, String bankName, BigDecimal total, List<LedgerEntryDto> entries) {
}
