package com.warehouse.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Kaydı 0'ın altına düşmüş stok satırı.
 *
 * @param receipts satır en son 0 ya da üstünde olduğundan beri eksiğe yol açan çıkışlar, en yeniden
 *                 geriye, bugünkü eksiği karşılayana kadar
 */
public record NegativeStockDto(Long stockId, StockDto.ProductDto product, StockDto.WarehouseDto warehouse, int missing,
                               List<Receipt> receipts) {

    /**
     * @param receiptNo makbuzu olmayan sevkiyatta {@code null}
     * @param quantity  bugünkü eksiğin bu çıkıştan gelen adedi
     */
    public record Receipt(String receiptNo, Long transferId, int quantity, LocalDate date) {}
}
