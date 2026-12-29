package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.util.List;

/**
 * Bir banka ödemesi ve kapattığı satışlar.
 *
 * @param entry       ödemenin defterdeki satırı; tutarı hesaba geçendir
 * @param gross       satış toplamı: hesaba geçen, banka kesintisi ve düşülen iade
 * @param sales       bağlı satışlar. Geri alınmış ödemede boştur; yalnızca geri alma cevabı,
 *                    yeniden bekleyen satışları taşır
 * @param cancellable isteyen kişi ödemeyi geri alabilir
 */
public record SettlementDto(LedgerEntryDto entry, BigDecimal gross, List<LedgerEntryDto> sales,
                            boolean cancellable) {
}
