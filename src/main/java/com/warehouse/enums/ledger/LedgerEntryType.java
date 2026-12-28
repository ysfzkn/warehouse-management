package com.warehouse.enums.ledger;

/** Defterdeki hareketin türü. Paranın yönünü tutar değil tür belirler. */
public enum LedgerEntryType {
    SALE,
    EXPENSE,
    BANK_DEPOSIT,
    CASH_IN,
    CASH_OUT,
    REGISTER_TRANSFER,
    OPENING_RECEIVABLE,
    BANK_SETTLEMENT,
    COUNT_SURPLUS,
    COUNT_SHORTAGE
}
