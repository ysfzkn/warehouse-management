package com.warehouse.repository;

import com.warehouse.entity.Order;
import com.warehouse.enums.OrderStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {
    Optional<Order> findByOrderNumber(String orderNumber);

    /**
     * Pessimistic write lock — SELECT ... FOR UPDATE.
     * Prevents the double-confirm race during concurrent state transitions
     * such as bank transfer confirmation / cancellation / expiry job.
     * Must be used within a transaction scope.
     */
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<Order> findByIdForUpdate(@Param("id") Long id);

    /** Siparişin veritabanındaki durumu; işlemde önceden okunmuş nesne bayat kalmış olabilir. */
    @Query("SELECT o.status FROM Order o WHERE o.id = :id")
    Optional<OrderStatus> findStatusById(@Param("id") Long id);

    /** Looks up an Order by the shipment id received via the cargo webhook. */
    Optional<Order> findByCargoProviderShipmentId(String cargoProviderShipmentId);

    /** Looks up an Order by tracking number — carrier-specific. */
    Optional<Order> findByCargoTrackingNo(String cargoTrackingNo);

    /**
     * Carrier performance counts: {@code [carrierName, shipped, delivered, problems]} for orders
     * created at or after {@code from}.
     *
     * <p>Counts only. Average delivery time is left to {@link #carrierDeliveryDurations} and
     * computed in Java: date arithmetic is the one thing HQL spells differently on every
     * database, and a report is not worth a query that works on H2 and fails on Postgres.
     */
    @Query("SELECT COALESCE(o.cargoProviderName, 'Bilinmiyor'), " +
           "COUNT(o), " +
           "SUM(CASE WHEN o.actualDeliveryDate IS NOT NULL THEN 1 ELSE 0 END), " +
           "SUM(CASE WHEN o.cargoStatus IN :problemStatuses THEN 1 ELSE 0 END) " +
           "FROM Order o " +
           "WHERE o.cargoTrackingNo IS NOT NULL AND o.createdAt >= :from " +
           "GROUP BY COALESCE(o.cargoProviderName, 'Bilinmiyor')")
    List<Object[]> carrierPerformance(@Param("from") LocalDateTime from,
                                       @Param("problemStatuses") java.util.Collection<String> problemStatuses);

    /** {@code [carrierName, createdAt, actualDeliveryDate]} for delivered orders in the window. */
    @Query("SELECT COALESCE(o.cargoProviderName, 'Bilinmiyor'), o.createdAt, o.actualDeliveryDate " +
           "FROM Order o " +
           "WHERE o.cargoTrackingNo IS NOT NULL AND o.createdAt >= :from " +
           "AND o.actualDeliveryDate IS NOT NULL")
    List<Object[]> carrierDeliveryDurations(@Param("from") LocalDateTime from);

    /**
     * Shipments due a tracking query: still in the given status, actually handed to a carrier,
     * and either never polled or last polled before {@code staleBefore}.
     *
     * <p>Replaces "load the first page of all orders, then filter in Java", which stopped seeing
     * shipped orders entirely once the table grew past one page. Oldest-first so nothing starves;
     * {@code COALESCE} keeps never-polled orders at the front on any database.
     */
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer " +
           "WHERE o.status = :status " +
           "AND o.cargoTrackingNo IS NOT NULL AND o.cargoTrackingNo <> '' " +
           "AND (o.cargoLastTrackedAt IS NULL OR o.cargoLastTrackedAt < :staleBefore) " +
           "ORDER BY COALESCE(o.cargoLastTrackedAt, o.createdAt) ASC")
    List<Order> findDueForCargoTracking(@Param("status") OrderStatus status,
                                         @Param("staleBefore") LocalDateTime staleBefore,
                                         Pageable pageable);

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer WHERE o.id = :id")
    Optional<Order> findByIdWithCustomer(@Param("id") Long id);

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer WHERE o.id IN :ids")
    List<Order> findAllWithCustomerByIds(@Param("ids") java.util.Collection<Long> ids);

    /**
     * Bu ürünlerden malı teslimle çıkmış siparişler. Pay kaydından önce teslim edilenler kalemin
     * ürünüyle bulunur. Teslim edilmiş siparişler birikerek arttığı için yalnızca sıralamaya
     * gereken sütunlar okunur.
     */
    @Query("SELECT o.id AS id, o.createdAt AS createdAt, c.phone AS customerPhone, "
        + "o.shippingAddressSnapshot AS shippingAddress FROM Order o LEFT JOIN o.customer c "
        + "WHERE o.status = com.warehouse.enums.OrderStatus.DELIVERED AND ("
        + "EXISTS (SELECT a.id FROM OrderStockAllocation a WHERE a.orderItem.order = o "
        + "AND a.productId IN :productIds AND a.quantity > a.releasedQuantity) "
        + "OR EXISTS (SELECT i.id FROM OrderItem i WHERE i.order = o AND i.product.id IN :productIds "
        + "AND i.stockId IS NOT NULL "
        + "AND NOT EXISTS (SELECT b.id FROM OrderStockAllocation b WHERE b.orderItem = i)))")
    List<DeliveredOrder> findDeliveredWithProducts(@Param("productIds") java.util.Collection<Long> productIds);

    interface DeliveredOrder {
        Long getId();
        LocalDateTime getCreatedAt();
        String getCustomerPhone();
        java.util.Map<String, Object> getShippingAddress();
    }

    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer")
    Page<Order> findAllWithCustomer(Pageable pageable);

    Page<Order> findByCustomerId(Long customerId, Pageable pageable);
    List<Order> findByCustomerId(Long customerId);
    List<Order> findByStatusAndCreatedAtBefore(OrderStatus status, LocalDateTime threshold);
    Optional<Order> findByStockTransferId(Long stockTransferId);
    long countByStatus(OrderStatus status);
    long countByCustomerId(Long customerId);

    /** True if the customer has a non-cancelled order containing the product (review eligibility). */
    @Query("SELECT CASE WHEN COUNT(o) > 0 THEN true ELSE false END FROM Order o JOIN o.items i " +
           "WHERE o.customer.id = :customerId AND i.product.id = :productId " +
           "AND o.status <> com.warehouse.enums.OrderStatus.CANCELLED")
    boolean hasPurchasedProduct(@Param("customerId") Long customerId, @Param("productId") Long productId);

    /** Ids of the customer's non-cancelled orders containing the product, newest first. */
    @Query("SELECT o.id FROM Order o JOIN o.items i " +
           "WHERE o.customer.id = :customerId AND i.product.id = :productId " +
           "AND o.status <> com.warehouse.enums.OrderStatus.CANCELLED ORDER BY o.createdAt DESC")
    List<Long> eligibleOrderIds(@Param("customerId") Long customerId, @Param("productId") Long productId, Pageable pageable);

    @Query("SELECT o FROM Order o WHERE o.status = :status AND o.paymentMethod = :paymentMethod AND o.bankTransferDeadline < :deadline")
    List<Order> findExpiredBankTransferOrders(@Param("status") com.warehouse.enums.OrderStatus status,
                                              @Param("paymentMethod") String paymentMethod,
                                              @Param("deadline") java.time.LocalDateTime deadline);

    @Query("SELECT o FROM Order o WHERE o.status = com.warehouse.enums.OrderStatus.PENDING_PAYMENT " +
           "AND o.paymentReminderAt IS NOT NULL AND o.paymentReminderAt <= :now AND o.paymentReminderSentAt IS NULL")
    List<Order> findPaymentRemindersDue(@Param("now") LocalDateTime now);
    Optional<Order> findByCustomerConfirmationTokenHash(String customerConfirmationTokenHash);

    /**
     * Public order tracking: queries by order number + customer e-mail.
     * The e-mail must match the one registered on the customer account.
     */
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer c WHERE o.orderNumber = :orderNumber AND LOWER(c.email) = LOWER(:email)")
    Optional<Order> findByOrderNumberAndCustomerEmail(@Param("orderNumber") String orderNumber,
                                                      @Param("email") String email);

    /**
     * Excel export source. Status/date are filtered in SQL and the customer is fetch-joined
     * (single-valued, so the row limit still applies in SQL) — the export used to read the
     * whole table with {@code PageRequest.of(0, Integer.MAX_VALUE)} and filter in Java.
     */
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer " +
           "WHERE (:status IS NULL OR o.status = :status) " +
           "AND o.createdAt >= :from AND o.createdAt <= :to ORDER BY o.createdAt DESC")
    List<Order> findForExport(@Param("status") OrderStatus status,
                              @Param("from") LocalDateTime from,
                              @Param("to") LocalDateTime to,
                              Pageable pageable);

    /**
     * Orders whose goods have physically left the warehouse recently — the third candidate pool
     * for the duplicate-delivery check, alongside customer-delivery transfers and manual stock
     * removals. Filtered by {@code updatedAt} so an old order that shipped this week still
     * counts; names are matched in Java (see {@link com.warehouse.util.TurkishText}).
     */
    @Query("SELECT o FROM Order o LEFT JOIN FETCH o.customer " +
           "WHERE o.status IN :statuses AND o.updatedAt >= :since ORDER BY o.updatedAt DESC")
    List<Order> findRecentDispatched(@Param("statuses") java.util.Collection<OrderStatus> statuses,
                                     @Param("since") LocalDateTime since,
                                     Pageable pageable);

    // ─── Sales dashboard aggregates ───────────────────────────────────────────
    // These replace the previous "load every order and filter in Java" approach: the
    // dashboard polls every 30 seconds, so a full table scan per widget did not scale.

    /** {@code [status, orderCount, revenueSum]} for orders created at or after {@code from}. */
    @Query("SELECT o.status, COUNT(o), COALESCE(SUM(o.grandTotal), 0) FROM Order o " +
           "WHERE o.createdAt >= :from GROUP BY o.status")
    List<Object[]> aggregateByStatusSince(@Param("from") LocalDateTime from);

    /**
     * {@code [orderCount, revenueSum]} for non-cancelled orders inside a half-open window.
     *
     * <p>Dönüş tipi bilerek {@code List<Object[]>}. Doğrudan {@code Object[]} yazıldığında
     * Spring Data bunu "sütunlardan oluşan tek satır" değil "satırlardan oluşan dizi" diye
     * yorumluyor ve tek satırlık sonucu bir kat daha sarmalıyor: {@code sonuc[0]} beklenen
     * sayı yerine iç dizinin kendisi oluyor, {@code (Number) sonuc[0]} de ClassCastException
     * atıyor. Derleme sırasında hiçbir uyarı yok, hata yalnızca çalışırken çıkıyor.</p>
     */
    @Query("SELECT COUNT(o), COALESCE(SUM(o.grandTotal), 0) FROM Order o " +
           "WHERE o.createdAt >= :from AND o.createdAt < :to AND o.status <> com.warehouse.enums.OrderStatus.CANCELLED")
    List<Object[]> aggregateBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /**
     * {@code [createdAt, grandTotal]} of non-cancelled orders since {@code from} — two scalar
     * columns instead of hydrated entities, so day/hour bucketing stays cheap and portable.
     */
    @Query("SELECT o.createdAt, COALESCE(o.grandTotal, 0) FROM Order o " +
           "WHERE o.createdAt >= :from AND o.status <> com.warehouse.enums.OrderStatus.CANCELLED")
    List<Object[]> findCreatedAtAndTotalSince(@Param("from") LocalDateTime from);

    /** {@code [paymentMethod, orderCount, revenueSum]} across all non-cancelled orders. */
    @Query("SELECT o.paymentMethod, COUNT(o), COALESCE(SUM(o.grandTotal), 0) FROM Order o " +
           "WHERE o.status <> com.warehouse.enums.OrderStatus.CANCELLED AND o.paymentMethod IS NOT NULL " +
           "GROUP BY o.paymentMethod")
    List<Object[]> aggregateByPaymentMethod();

    /** {@code [productName, quantitySum, revenueSum]} — best sellers, highest revenue first. */
    @Query("SELECT p.name, COALESCE(SUM(i.quantity), 0), COALESCE(SUM(i.lineTotal), 0) " +
           "FROM OrderItem i JOIN i.order o JOIN i.product p " +
           "WHERE o.status <> com.warehouse.enums.OrderStatus.CANCELLED " +
           "GROUP BY p.name ORDER BY SUM(i.lineTotal) DESC")
    List<Object[]> aggregateTopProducts(Pageable pageable);
}
