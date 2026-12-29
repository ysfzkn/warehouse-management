package com.warehouse.service.ledger;

import java.math.BigDecimal;

/** Günlük'te tutarın biçimi: {@code NUMERIC(14,2)}. Fazla ondalık reddedilir, yuvarlanmaz. */
final class LedgerAmounts {

    static final int DECIMALS = 2;
    /** Sütuna sığmayan ilk tutar. */
    private static final BigDecimal LIMIT = BigDecimal.TEN.pow(12);

    private LedgerAmounts() {
    }

    /** İşaretine bakılmaz; onu çağıran denetler. */
    static boolean isStorable(BigDecimal amount) {
        return amount.compareTo(LIMIT) < 0 && amount.stripTrailingZeros().scale() <= DECIMALS;
    }
}
