package com.warehouse.dto;

import java.time.LocalDateTime;

/**
 * Stok miktarının elle değiştirilmesi.
 *
 * @param by değiştiren kullanıcının adı
 * @param oldQuantity miktarların ayrı tutulmadığı eski kayıtta {@code null}
 * @param newQuantity miktarların ayrı tutulmadığı eski kayıtta {@code null}
 * @param change azalmada eksi
 */
public record SlipCorrectionDto(Long productId, LocalDateTime at, String by,
                                Integer oldQuantity, Integer newQuantity, Integer change) {
}
