package com.warehouse.enums.ledger;

/** Defterdeki hareketin türü. Paranın yönünü tutar değil tür belirler. */
public enum LedgerEntryType {
    SALE("Satış"),
    EXPENSE("Gider"),
    BANK_DEPOSIT("Kasadan bankaya"),
    CASH_IN("Kasaya para koyma"),
    CASH_OUT("Kasadan para alma"),
    REGISTER_TRANSFER("Kasalar arası aktarım"),
    OPENING_RECEIVABLE("Devreden banka alacağı"),
    BANK_SETTLEMENT("Banka ödemesi"),
    COUNT_SURPLUS("Kasa fazlası"),
    COUNT_SHORTAGE("Kasa açığı"),
    /** Satışa eklenmez; satış, planın kendi gününde sayılmıştır. */
    INSTALMENT_COLLECTION("Taksit tahsilatı"),
    OPENING_INSTALMENT("Devreden taksit"),
    BANK_TRANSFER("Virman"),
    BANK_IN("Hesaba giren diğer para"),
    BANK_OUT("Hesaptan çıkan diğer para");

    private final String label;

    LedgerEntryType(String label) {
        this.label = label;
    }

    /** Kullanıcıya gösterilen ad. */
    public String label() {
        return label;
    }
}
