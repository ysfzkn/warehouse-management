package com.warehouse.repository;

import com.warehouse.entity.StockTransferItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Repository
public interface StockTransferItemRepository extends JpaRepository<StockTransferItem, Long> {

    /** Yola çıkmış ya da planlanmış, payı henüz kapanmamış kalemler. */
    @Query("SELECT i FROM StockTransferItem i WHERE i.transfer.orderId = :orderId "
        + "AND i.transfer.status = com.warehouse.enums.TransferStatus.IN_TRANSIT ORDER BY i.id")
    List<StockTransferItem> findOnTheRoadByOrderId(@Param("orderId") Long orderId);

    /** Siparişin depodan çıkmış kalemleri, çıkış sırasıyla. */
    @Query("SELECT i FROM StockTransferItem i WHERE i.transfer.orderId = :orderId "
        + "AND i.transfer.status = com.warehouse.enums.TransferStatus.COMPLETED ORDER BY i.id")
    List<StockTransferItem> findCompletedByOrderId(@Param("orderId") Long orderId);

    /*
     * Aşağıdakiler nesne değil yalnızca gereken sütunları okur: kalemin fotoğrafı ters taraftan
     * eşlendiği için Hibernate onu her kalemde ayrı sorguyla yüklüyor.
     */

    /** Yoldaki sevkiyatların siparişlerden sahiplendiği adetler. */
    @Query("SELECT t.orderId AS orderId, i.product.id AS productId, i.stockId AS stockId, "
        + "i.orderQuantity AS units FROM StockTransferItem i JOIN i.transfer t "
        + "WHERE t.orderId IN :orderIds AND t.status = com.warehouse.enums.TransferStatus.IN_TRANSIT")
    List<ShippedForOrder> findClaimsOnTheRoad(@Param("orderIds") Collection<Long> orderIds);

    /**
     * {@link #findClaimsOnTheRoad} adetlerinin, siparişin hâlâ açık duran payından beklenen kısmı;
     * siparişin kendi tesliminde düşmüş olanlar sayılmaz.
     */
    @Query("SELECT t.orderId AS orderId, i.product.id AS productId, i.stockId AS stockId, "
        + "i.orderQuantity - i.deductedByOrder AS units FROM StockTransferItem i JOIN i.transfer t "
        + "WHERE t.orderId IN :orderIds AND t.status = com.warehouse.enums.TransferStatus.IN_TRANSIT")
    List<ShippedForOrder> findOpenClaimsOnTheRoad(@Param("orderIds") Collection<Long> orderIds);

    /** Tamamlanmış sevkiyatlarla siparişten çıkmış, geri gelmemiş adetler. */
    @Query("SELECT t.orderId AS orderId, i.product.id AS productId, i.stockId AS stockId, "
        + "i.orderQuantity - i.returnedQuantity AS units FROM StockTransferItem i JOIN i.transfer t "
        + "WHERE t.orderId IN :orderIds AND t.status = com.warehouse.enums.TransferStatus.COMPLETED "
        + "AND i.orderQuantity > i.returnedQuantity")
    List<ShippedForOrder> findDeliveredByShipments(@Param("orderIds") Collection<Long> orderIds);

    interface ShippedForOrder {
        Long getOrderId();
        Long getProductId();
        /** Satır silindiyse {@code null}. */
        Long getStockId();
        Integer getUnits();
    }

    /**
     * Bu ürünlerin siparişe bağlı, iptal edilmemiş ve elle fişi olmayan sevkiyatları; en yeni sipariş
     * önce. Sonradan girilen fiş bunlardan birinin kâğıdı olabilir. Geri gelmiş mal da sayılır: çıkışı
     * stoktan bir kez düşmüştür.
     */
    @Query("SELECT o.id AS orderId, c.phone AS customerPhone, o.shippingAddressSnapshot AS shippingAddress, "
        + "i.product.name AS productName, t.id AS transferId, r.receiptNo AS receiptNo "
        + "FROM StockTransferItem i JOIN i.transfer t JOIN Order o ON o.id = t.orderId LEFT JOIN o.customer c "
        + "LEFT JOIN DeliveryReceipt r ON r.transfer = t WHERE i.product.id IN :productIds "
        + "AND t.paperSlipNo IS NULL AND t.status <> com.warehouse.enums.TransferStatus.CANCELLED "
        + "ORDER BY o.createdAt DESC, o.id DESC, i.id")
    List<WrittenForOrder> findOrderShipmentsWithoutSlip(@Param("productIds") Collection<Long> productIds);

    interface WrittenForOrder {
        Long getOrderId();
        String getCustomerPhone();
        Map<String, Object> getShippingAddress();
        String getProductName();
        Long getTransferId();
        /** Makbuzu olmayan sevkiyatta {@code null}. */
        String getReceiptNo();
    }

    /** Bu satırlarda yoldaki sevkiyatların kendi ayırdığı adetler; siparişin payı sayılmaz. */
    @Query("SELECT i.stockId AS stockId, t.id AS transferId, t.customerFullName AS customerName, "
        + "t.scheduledDeliveryAt AS scheduledDeliveryAt, i.quantity - i.orderQuantity AS units "
        + "FROM StockTransferItem i JOIN i.transfer t WHERE i.stockId IN :stockIds "
        + "AND t.status = com.warehouse.enums.TransferStatus.IN_TRANSIT AND i.quantity > i.orderQuantity "
        + "ORDER BY t.id, i.id")
    List<HeldByShipment> findReservationsOnTheRoad(@Param("stockIds") Collection<Long> stockIds);

    interface HeldByShipment {
        Long getStockId();
        Long getTransferId();
        String getCustomerName();
        LocalDateTime getScheduledDeliveryAt();
        Integer getUnits();
    }

    /**
     * Siparişlerin payını taşıyan açık planlar: malın çıkacağı satır başına planlı adet ve en erken
     * teslim zamanı. Satır ürünü de belirler; plan payı kendi satırına taşıdığı için adetler o
     * satırdaki payla karşılaştırılabilir.
     */
    @Query("SELECT t.orderId AS orderId, i.stockId AS stockId, MIN(t.scheduledDeliveryAt) AS deliveryAt, "
        + "SUM(i.orderQuantity - i.deductedByOrder) AS units "
        + "FROM StockTransferItem i JOIN i.transfer t WHERE t.orderId IN :orderIds "
        + "AND t.status = com.warehouse.enums.TransferStatus.IN_TRANSIT AND t.scheduledDeliveryAt IS NOT NULL "
        + "AND i.orderQuantity > i.deductedByOrder GROUP BY t.orderId, i.stockId")
    List<PlannedForOrder> findPlannedDeliveries(@Param("orderIds") Collection<Long> orderIds);

    interface PlannedForOrder {
        Long getOrderId();
        /** Satır silindiyse {@code null}. */
        Long getStockId();
        LocalDateTime getDeliveryAt();
        Long getUnits();
    }

    /**
     * Bu satırları 0'ın altına iten çıkışlar, en yeniden geriye. İade gelen adet önce eksiği
     * kapatır; kalemdeki eksik adet iadede değişmediği için burada düşülür.
     */
    @Query("SELECT i.stockId AS stockId, t.id AS transferId, r.receiptNo AS receiptNo, "
        + "t.completedDate AS completedAt, i.shortageQuantity - i.returnedQuantity AS units "
        + "FROM StockTransferItem i JOIN i.transfer t LEFT JOIN DeliveryReceipt r ON r.transfer = t "
        + "WHERE i.stockId IN :stockIds AND i.shortageQuantity > i.returnedQuantity "
        + "AND t.status = com.warehouse.enums.TransferStatus.COMPLETED "
        + "ORDER BY t.completedDate DESC, t.id DESC, i.id")
    List<ShortExit> findExitsBelowZero(@Param("stockIds") Collection<Long> stockIds);

    /** Bu satırda eksiği hâlâ yazılı duran kalemler. */
    @Query("SELECT i FROM StockTransferItem i WHERE i.stockId = :stockId AND i.shortageQuantity > 0")
    List<StockTransferItem> findShortOnRow(@Param("stockId") Long stockId);

    interface ShortExit {
        Long getStockId();
        Long getTransferId();
        /** Makbuzu olmayan sevkiyatta {@code null}. */
        String getReceiptNo();
        LocalDateTime getCompletedAt();
        Integer getUnits();
    }
}
