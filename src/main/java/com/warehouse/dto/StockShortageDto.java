package com.warehouse.dto;

/**
 * Bir stok satırında çıkışa yetmeyen adet.
 *
 * @param stockId satır henüz kaydedilmediyse {@code null}
 * @param available bu çıkışın kullanabileceği adet, kendi ayırdığı mal dahil; eksi olabilir
 * @param requested satırdan çıkmak istenen toplam adet
 * @param onShelf satırdaki fiziksel adet, başkasına ayrılmış olsa bile; eksi stokta 0
 * @param blockedByConsignment emanet depo: eksik onayla geçilemez
 */
public record StockShortageDto(Long stockId, Long productId, String productName, String warehouseName,
                               int available, int requested, int shortage, int onShelf,
                               boolean blockedByConsignment) {
}
