package com.warehouse.service;

import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.repository.StockTransferItemRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makbuz kalemlerinde yazılı eksiklerin ömrü.
 *
 * <p>Satır 0'a ya da üstüne çıkınca o güne kadarki eksikler kapanmıştır. Kalemde yazılı kalsalardı
 * sonraki ilgisiz bir eksik, malı çoktan girilmiş makbuza bağlanır ve aynı giriş ikinci kez
 * yapılırdı. Stoğu artıran çok sayıda yol var, 0'ın altına indiren ise yalnızca çıkış ve sipariş
 * teslimi; bu yüzden eskiler satır yeniden eksiye inerken silinir.</p>
 */
@Component
public class ReceiptShortages {

    private final StockTransferItemRepository shipmentItems;

    public ReceiptShortages(StockTransferItemRepository shipmentItems) {
        this.shipmentItems = shipmentItems;
    }

    /**
     * Stoğu düşüren yol, yeni eksiği kaleme yazmadan önce çağırır; satır kilitli olmalıdır. Zaten
     * eksideki satırda bir şey yapmaz: oradaki eksikler hâlâ açıktır.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void closeOldOnesIfNewlyShort(Stock row, int quantityBefore) {
        if (quantityBefore < 0 || row.getQuantity() >= 0) return;
        // Toplu UPDATE değil: bu işlemde yüklü kalem eski değeri geri yazardı.
        for (StockTransferItem item : shipmentItems.findShortOnRow(row.getId())) {
            item.setShortageQuantity(0);
        }
    }
}
