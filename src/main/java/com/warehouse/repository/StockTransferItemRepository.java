package com.warehouse.repository;

import com.warehouse.entity.StockTransferItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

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
}
