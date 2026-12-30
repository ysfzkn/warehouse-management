package com.warehouse.service.ledger;

import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;

import java.math.BigDecimal;

/** Gün kapanışının geçmişe yazılan hâli. Tarih metin olarak tutulur. */
record ClosingSnapshot(Long registerId, String registerName, String date, BigDecimal expected, BigDecimal counted,
                       String branchName) {

    static ClosingSnapshot of(DayClosing closing) {
        CashRegister register = closing.getRegister();
        return new ClosingSnapshot(register.getId(), register.getName(), closing.getClosingDate().toString(),
                LedgerAmounts.scaled(closing.getExpected()), LedgerAmounts.scaled(closing.getCounted()),
                register.getBranch().getName());
    }
}
