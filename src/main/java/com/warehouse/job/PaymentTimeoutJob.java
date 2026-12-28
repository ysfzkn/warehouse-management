package com.warehouse.job;

import com.warehouse.entity.Order;
import com.warehouse.entity.PaymentTransaction;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.PaymentStatus;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.PaymentTransactionRepository;
import com.warehouse.service.CouponService;
import com.warehouse.service.OrderAllocationService;
import com.warehouse.util.OrderStatusHistoryFactory;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

@Component
public class PaymentTimeoutJob {

    private static final Logger logger = LoggerFactory.getLogger(PaymentTimeoutJob.class);

    private final PaymentTransactionRepository paymentRepo;
    private final OrderRepository orderRepo;
    private final OrderStatusHistoryRepository statusHistoryRepo;
    private final OrderAllocationService orderAllocations;
    private final CouponService couponService;
    private final TransactionTemplate perPayment;

    public PaymentTimeoutJob(PaymentTransactionRepository paymentRepo,
                              OrderRepository orderRepo,
                              OrderStatusHistoryRepository statusHistoryRepo,
                              OrderAllocationService orderAllocations,
                              CouponService couponService,
                              PlatformTransactionManager transactionManager) {
        this.paymentRepo = paymentRepo;
        this.orderRepo = orderRepo;
        this.statusHistoryRepo = statusHistoryRepo;
        this.orderAllocations = orderAllocations;
        this.couponService = couponService;
        this.perPayment = new TransactionTemplate(transactionManager);
    }

    /**
     * Each payment gets its own transaction: one failure cannot roll the others back, and the job
     * never holds one order's stock rows while waiting for the next order's lock.
     */
    @Scheduled(fixedRate = 60000) // Every 60 seconds
    @SchedulerLock(name = "paymentTimeout", lockAtMostFor = "PT50S", lockAtLeastFor = "PT30S")
    public void cleanupExpiredPayments() {
        List<PaymentTransaction> expired = paymentRepo.findExpiredTransactions(
            List.of(PaymentStatus.PROCESSING), LocalDateTime.now());

        for (PaymentTransaction tx : expired) {
            try {
                perPayment.executeWithoutResult(status -> expireOne(tx.getId(), tx.getOrder().getId()));
            } catch (Exception e) {
                logger.error("Error processing timeout for txId={}", tx.getId(), e);
            }
        }
        if (!expired.isEmpty()) {
            logger.info("Payment timeout job: processed {} expired transactions", expired.size());
        }
    }

    private void expireOne(Long paymentId, Long orderId) {
        // Lock first, then read the payment: the gateway's answer may have arrived since the list was read.
        Order order = orderRepo.findByIdForUpdate(orderId).orElseThrow();
        PaymentTransaction tx = paymentRepo.findById(paymentId).orElseThrow();
        if (tx.getStatus() != PaymentStatus.PROCESSING) return;

        tx.setStatus(PaymentStatus.TIMEOUT);
        paymentRepo.save(tx);
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) return;

        // Release reserved stock and the coupon use while the order is still open
        orderAllocations.releaseRemaining(order, "ödeme süresi doldu");
        couponService.release(orderId);

        order.setStatus(OrderStatus.CANCELLED);
        orderRepo.save(order);

        statusHistoryRepo.save(OrderStatusHistoryFactory.create(
            order, OrderStatus.PENDING_PAYMENT, OrderStatus.CANCELLED,
            "system", "TIMEOUT_JOB", "Ödeme süresi doldu (3D Secure timeout)"));

        logger.info("Payment timeout: txId={}, orderId={} cancelled, stock released", paymentId, orderId);
    }
}
