package com.warehouse.enums;

/** Çıkışta stok yetmezse ne yapılacağı. */
public enum ShortagePolicy {
    /** Çıkış durur. */
    REJECT,
    /** Kullanıcı eksik adedi onayladıysa stok eksiye düşebilir. */
    ALLOW
}
