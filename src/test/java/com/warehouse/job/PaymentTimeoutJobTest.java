package com.warehouse.job;

import com.warehouse.entity.*;
import com.warehouse.enums.*;
import com.warehouse.repository.*;
import com.warehouse.testutil.TestDataFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentTimeoutJobTest {

    @Mock private PaymentTransactionRepository paymentRepo;
    @Mock private OrderRepository orderRepo;
    @Mock private OrderStatusHistoryRepository statusHistoryRepo;
    @Mock private com.warehouse.service.OrderAllocationService orderAllocations;
    @Mock private com.warehouse.service.CouponService couponService;
    @Mock private org.springframework.transaction.PlatformTransactionManager transactionManager;

    private PaymentTimeoutJob job;

    @BeforeEach
    void setUp() {
        job = new PaymentTimeoutJob(paymentRepo, orderRepo, statusHistoryRepo, orderAllocations, couponService,
            transactionManager);
    }

    @Test
    void should_timeout_expired_processing_transactions() {
        Customer customer = TestDataFactory.createCustomer();
        Order order = TestDataFactory.createOrder(customer);
        PaymentTransaction tx = TestDataFactory.createPaymentTransaction(order);
        tx.setStatus(PaymentStatus.PROCESSING);
        tx.setExpiresAt(LocalDateTime.now().minusMinutes(5));

        when(paymentRepo.findExpiredTransactions(eq(List.of(PaymentStatus.PROCESSING)), any()))
            .thenReturn(List.of(tx));
        when(orderRepo.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepo.findById(tx.getId())).thenReturn(Optional.of(tx));
        when(paymentRepo.save(any())).thenReturn(tx);
        when(orderRepo.save(any())).thenReturn(order);

        job.cleanupExpiredPayments();

        verify(paymentRepo).save(argThat(t -> t.getStatus() == PaymentStatus.TIMEOUT));
        verify(orderRepo).save(argThat(o -> o.getStatus() == OrderStatus.CANCELLED));
        verify(statusHistoryRepo).save(any());
    }

    /** The gateway may answer between the job reading its list and locking the order. */
    @Test
    void should_leave_a_payment_that_was_answered_meanwhile() {
        Order order = TestDataFactory.createOrder(TestDataFactory.createCustomer());
        PaymentTransaction listed = TestDataFactory.createPaymentTransaction(order);
        listed.setStatus(PaymentStatus.PROCESSING);
        PaymentTransaction current = TestDataFactory.createPaymentTransaction(order);
        current.setId(listed.getId());
        current.setStatus(PaymentStatus.SUCCESS);

        when(paymentRepo.findExpiredTransactions(any(), any())).thenReturn(List.of(listed));
        when(orderRepo.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepo.findById(listed.getId())).thenReturn(Optional.of(current));

        job.cleanupExpiredPayments();

        verify(paymentRepo, never()).save(any());
        verifyNoInteractions(orderAllocations, couponService);
    }

    @Test
    void should_not_process_when_no_expired_transactions() {
        when(paymentRepo.findExpiredTransactions(any(), any())).thenReturn(List.of());

        job.cleanupExpiredPayments();

        verify(orderRepo, never()).save(any());
    }
}
