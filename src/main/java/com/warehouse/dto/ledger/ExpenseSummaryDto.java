package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.util.List;

/** Bir dönemin giderleri, türlere göre büyükten küçüğe. */
public record ExpenseSummaryDto(BigDecimal total, List<Line> lines) {

    /** @param categoryId banka kesintisi satırında boştur */
    public record Line(Long categoryId, String name, BigDecimal amount) {
    }
}
