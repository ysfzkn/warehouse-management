package com.warehouse.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Kaydı 0'ın altına düşmüş stok satırı.
 *
 * @param receipts eksiğe yol açan çıkışlar, en yeniden geriye, bugünkü eksiği karşılayana kadar
 */
public record NegativeStockDto(Long stockId, StockDto.ProductDto product, StockDto.WarehouseDto warehouse, int missing,
                               List<Receipt> receipts) {

    /**
     * @param receiptNo makbuzu olmayan sevkiyatta {@code null}
     * @param quantity  çıkışın stoğu eksiye ittiği, geri gelmemiş adet
     */
    public record Receipt(String receiptNo, Long transferId, int quantity, LocalDate date) {}
}
