package com.warehouse.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Kullanıcının uyarıda görüp onayladığı eksik adet.
 *
 * <p>Tek bir "yine de kaydet" işareti yetmezdi: form açıkken stok azalmışsa kullanıcı görmediği
 * bir eksiği onaylamış olurdu.</p>
 */
public record AcknowledgedShortage(
    @NotNull(message = "Eksik onayında ürün zorunludur") Long productId,
    @NotNull(message = "Eksik onayında adet zorunludur")
    @Min(value = 1, message = "Onaylanan eksik en az 1 olmalıdır") Integer quantity) {
}
