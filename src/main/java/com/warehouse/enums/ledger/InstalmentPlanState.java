package com.warehouse.enums.ledger;

/** Taksit planı listesinin süzgeci. */
public enum InstalmentPlanState {
    OVERDUE,
    /** Gecikmiş ya da önümüzdeki 7 gün içinde vadesi gelen. */
    DUE,
    OPEN,
    CLOSED,
    ALL
}
