package com.warehouse.repository;

import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface OrderStockAllocationRepository extends JpaRepository<OrderStockAllocation, Long> {

    @Query("SELECT a FROM OrderStockAllocation a WHERE a.orderItem.order.id = :orderId ORDER BY a.id")
    List<OrderStockAllocation> findByOrderId(@Param("orderId") Long orderId);

    /** Hiç payı olmayan kalemler: pay kaydı tutulmadan önce açılmış siparişler. */
    @Query("SELECT oi FROM OrderItem oi WHERE oi.order.id = :orderId "
        + "AND NOT EXISTS (SELECT a.id FROM OrderStockAllocation a WHERE a.orderItem = oi) "
        + "ORDER BY oi.id")
    List<OrderItem> findItemsWithoutAllocations(@Param("orderId") Long orderId);

    String WITH_ORDER = "SELECT a FROM OrderStockAllocation a JOIN FETCH a.orderItem i "
        + "JOIN FETCH i.order o JOIN FETCH o.customer ";
    String OPEN = "AND a.quantity > a.shippedQuantity + a.releasedQuantity ORDER BY a.id";

    @Query(WITH_ORDER + "WHERE o.id IN :orderIds ORDER BY a.id")
    List<OrderStockAllocation> findByOrderIds(@Param("orderIds") Collection<Long> orderIds);

    @Query(WITH_ORDER + "WHERE a.productId IN :productIds " + OPEN)
    List<OrderStockAllocation> findOpenByProductIds(@Param("productIds") Collection<Long> productIds);

    @Query(WITH_ORDER + "WHERE a.stockId IN :stockIds " + OPEN)
    List<OrderStockAllocation> findOpenByStockIds(@Param("stockIds") Collection<Long> stockIds);

    /**
     * Pay kaydından önce sevkiyatla teslim edilmiş siparişlerden, bu ürünler için payı hiç
     * yazılmamış olanlar. Yalnızca bir kısmı çıkmışsa kalanı hâlâ ayrılmış duruyordur.
     */
    @Query("SELECT DISTINCT i.order.id FROM OrderItem i WHERE i.product.id IN :productIds "
        + "AND i.order.status = com.warehouse.enums.OrderStatus.DELIVERED AND i.stockId IS NOT NULL "
        + "AND NOT EXISTS (SELECT a.id FROM OrderStockAllocation a WHERE a.orderItem = i) "
        + "AND EXISTS (SELECT t.id FROM StockTransfer t WHERE t.orderId = i.order.id "
        + "AND t.status = com.warehouse.enums.TransferStatus.COMPLETED)")
    List<Long> findUnrecordedOrdersDeliveredByShipment(@Param("productIds") Collection<Long> productIds);

    /** Bu siparişlerden payı hiç yazılmamış ama stok satırı bilinen kalemi olanlar. */
    @Query("SELECT DISTINCT i.order.id FROM OrderItem i WHERE i.order.id IN :orderIds AND i.stockId IS NOT NULL "
        + "AND NOT EXISTS (SELECT a.id FROM OrderStockAllocation a WHERE a.orderItem = i)")
    List<Long> findOrderIdsWithUnrecordedItems(@Param("orderIds") Collection<Long> orderIds);
}
