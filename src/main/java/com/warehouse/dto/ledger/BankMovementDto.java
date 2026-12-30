package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Bir hesabın hareketi; yön, sorulan bankaya göredir. */
public record BankMovementDto(LedgerEntryDto entry, Direction direction) {

    public enum Direction { IN, OUT }

    /**
     * @param in      süzülen dönemde hesaba giren
     * @param out     süzülen dönemde hesaptan çıkan
     * @param balance kayıtlara göre bugünkü bakiye; yönetici değilse ya da başlangıcı girilmemişse boş
     */
    public record TotalsDto(BigDecimal in, BigDecimal out, BigDecimal balance, LocalDate openingDate) {
    }
}
