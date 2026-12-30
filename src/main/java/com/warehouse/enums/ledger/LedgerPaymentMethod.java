package com.warehouse.enums.ledger;

public enum LedgerPaymentMethod {
    CASH,
    CARD,
    TRANSFER,
    /** Yalnızca giderde: havale dışında hesaptan çıkan ödeme, örneğin senet ya da otomatik ödeme. */
    BANK,
    /** Yalnızca satışta: para satış günü değil, tahsilat hareketleriyle gelir. */
    INSTALMENT;

    /** Para kasadan değil bankadan geçer: banka sorulur, kasa sorulmaz. */
    public boolean isThroughBank() {
        return this == CARD || this == TRANSFER || this == BANK;
    }
}
