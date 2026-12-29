package com.warehouse.repository;

import com.warehouse.entity.TransferReturn;
import com.warehouse.entity.TransferReturnItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TransferReturnRepository extends JpaRepository<TransferReturn, Long> {

    /**
     * Newest first — the panel shows the latest return at the top, and the items are fetched
     * along with it so rendering the history does not fan out into a query per return.
     */
    @Query("""
        SELECT DISTINCT r FROM TransferReturn r
          LEFT JOIN FETCH r.items i
          LEFT JOIN FETCH i.transferItem ti
          LEFT JOIN FETCH ti.product
         WHERE r.transfer.id = :transferId
         ORDER BY r.returnedAt DESC, r.id DESC
    """)
    List<TransferReturn> findByTransferId(Long transferId);

    /** Siparişin sevkiyatlarından, verilen andan sonra kaydedilmiş iade kalemleri. */
    @Query("SELECT i FROM TransferReturnItem i WHERE i.transferReturn.transfer.orderId = :orderId "
        + "AND i.transferItem IS NOT NULL AND i.transferReturn.createdAt > :since")
    List<TransferReturnItem> findItemsRecordedAfter(@Param("orderId") Long orderId,
                                                    @Param("since") LocalDateTime since);
}
