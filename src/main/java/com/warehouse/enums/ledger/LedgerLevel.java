package com.warehouse.enums.ledger;

/**
 * Bir kişinin bir mağazadaki yetkisi. Sıra anlamlıdır: her seviye öncekilerin yaptığını da yapar.
 * "Erişim yok" bir değer değildir, yetki satırının olmamasıdır.
 */
public enum LedgerLevel {
    VIEW,
    RECORD,
    MANAGE;

    public boolean covers(LedgerLevel required) {
        return compareTo(required) >= 0;
    }
}
