package com.warehouse.repository;

import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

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
}
