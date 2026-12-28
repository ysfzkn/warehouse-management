package com.warehouse.service.ledger;

import com.warehouse.entity.ledger.LedgerEntry;

import java.math.BigDecimal;
import java.util.List;

/**
 * Banka ödemesinin geri alınırken geçmişe yazılan hâli. Satışların bağı kalktığı için ödemenin
 * hangi satışları kapattığı yalnızca burada kalır. Tarih metin olarak tutulur.
 */
record SettlementSnapshot(String date, Long bankId, String bankName, BigDecimal netAmount,
                          BigDecimal commission, BigDecimal refundDeducted, List<Line> entries) {

    static SettlementSnapshot of(LedgerEntry settlement, List<LedgerEntry> sales) {
        return new SettlementSnapshot(settlement.getEntryDate().toString(),
                settlement.getBank().getId(), settlement.getBank().getName(),
                settlement.getAmount().setScale(LedgerAmounts.DECIMALS),
                settlement.getCommission().setScale(LedgerAmounts.DECIMALS),
                settlement.getRefundDeducted().setScale(LedgerAmounts.DECIMALS),
                sales.stream()
                        .map(sale -> new Line(sale.getId(), sale.getAmount().setScale(LedgerAmounts.DECIMALS)))
                        .toList());
    }

    record Line(Long id, BigDecimal amount) {
    }
}
