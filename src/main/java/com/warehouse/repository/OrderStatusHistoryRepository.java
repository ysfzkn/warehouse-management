package com.warehouse.repository;

import com.warehouse.entity.OrderStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, Long> {
    List<OrderStatusHistory> findByOrderIdOrderByCreatedAtDesc(Long orderId);

    /** Siparişin bir duruma ilk gelişi. */
    Optional<OrderStatusHistory> findFirstByOrderIdAndNewStatusOrderByIdAsc(Long orderId, String newStatus);

    boolean existsByOrderIdAndNewStatus(Long orderId, String newStatus);
}
