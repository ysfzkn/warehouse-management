package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.util.List;

/**
 * Bir bankada bekleyen para; isteyen kişinin gördüğü kart kayıtlarından, eskiden yeniye.
 *
 * @param expectedNet beklenen kesintiler düşülmüş toplam; kesintisi girilmemiş kayıt tutarıyla sayılır
 */
public record PendingBankDto(Long bankId, String bankName, BigDecimal total, List<LedgerEntryDto> entries,
                             BigDecimal expectedNet) {
}
