package com.warehouse.dto.ledger;

import java.math.BigDecimal;

/**
 * Süzülen hareketlerin toplamları; iptaller sayılmaz.
 *
 * @param expenses   giderler ve banka kesintisi
 * @param commission yalnızca banka kesintisi; {@code expenses} içinde de sayılmıştır
 * @param net        {@code sales − expenses}
 * @param settled    bankadan hesaba geçen; satışa eklenmez
 */
public record LedgerTotalsDto(
        BigDecimal sales,
        BigDecimal cashSales,
        BigDecimal cardSales,
        BigDecimal transferSales,
        BigDecimal expenses,
        BigDecimal commission,
        BigDecimal net,
        BigDecimal settled) {
}
