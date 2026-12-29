package com.warehouse.enums;

/** Elle fişin tarihinden sonra stoğu elle düzeltilmiş kalemde kullanıcının seçimi. */
public enum SlipStockDecision {
    /** Düzeltme bu malı kapsamıyor; kalem stoktan düşer. */
    DEDUCT,
    /** Stok zaten düzeltilmiş; kalem yalnızca makbuza yazılır. */
    RECORD_ONLY
}
