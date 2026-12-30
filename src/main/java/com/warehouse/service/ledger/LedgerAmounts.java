package com.warehouse.service.ledger;

import com.warehouse.util.Locales;

import java.math.BigDecimal;

/** Günlük'te tutarın biçimi: {@code NUMERIC(14,2)}. Fazla ondalık reddedilir, yuvarlanmaz. */
final class LedgerAmounts {

    static final int DECIMALS = 2;
    /** Sütuna sığmayan ilk tutar. */
    private static final BigDecimal LIMIT = BigDecimal.TEN.pow(12);

    private LedgerAmounts() {
    }

    /** Hata metinlerindeki yazım: "10.000,00 TL". */
    static String text(BigDecimal amount) {
        return String.format(Locales.TR, "%,.2f TL", amount);
    }

    static BigDecimal scaled(BigDecimal amount) {
        return amount.setScale(DECIMALS);
    }

    /** İşaretine bakılmaz; onu çağıran denetler. */
    static boolean isStorable(BigDecimal amount) {
        return amount.abs().compareTo(LIMIT) < 0 && amount.stripTrailingZeros().scale() <= DECIMALS;
    }
}
