package com.warehouse.enums.ledger;

public enum LedgerPaymentMethod {
    CASH,
    CARD,
    TRANSFER,
    /** Yalnızca satışta: para satış günü değil, tahsilat hareketleriyle gelir. */
    INSTALMENT
}
