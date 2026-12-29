package com.warehouse.service;

import com.warehouse.constants.NotificationMessages;
import com.warehouse.dto.CarrierAssignmentRequest;
import com.warehouse.dto.NotificationRequest;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.TransferApprovalStatus;
import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferType;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Sevkiyat kapanırken ona başka bir işlem de yazarsa kapanış geri alınmamalı.
 *
 * <p>Sevkiyat kaydı bütün sütunlarıyla yazılır. Açık planı kilitlemeden okuyup kaydeden bir yol,
 * arada tamamlanan teslimatı yeniden "yolda" yapıyordu: mal stoktan düşmüşken plan açık kalıyor,
 * ikinci kapatma aynı malı bir kez daha düşüyordu.</p>
 */
class PlannedDeliveryConcurrencyTest extends OrderReservationFixture {

    /** Öbür işlemin kilide dayanması için tanınan süre; H2'nin kilit bekleme sınırının altında. */
    private static final long HEAD_START_MS = 700;

    @Autowired private ScheduledDeliveryReminderService reminderService;
    @Autowired private PlatformTransactionManager transactionManager;

    private final ExecutorService colleague = Executors.newSingleThreadExecutor();
    private Stock washer;

    @BeforeEach
    void stockTheWarehouse() {
        washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);
    }

    @AfterEach
    void stopColleague() {
        colleague.shutdownNow();
    }

    @Test
    @DisplayName("Kapanan teslimat aynı anda ertelenemez")
    void reschedulingCannotReopenAClosedDelivery() throws Exception {
        Long planned = plannedDelivery();

        Throwable refusal = during(() -> close(planned), () -> transferService.rescheduleDelivery(
                planned, LocalDateTime.now().plusDays(9), "Araç yok"));

        assertDeliveredOnce(planned);
        assertRefused(refusal, ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("Kapanırken atanan taşıyıcı kaydedilir, teslimat kapalı kalır")
    void assigningACarrierKeepsTheDeliveryClosed() throws Exception {
        Long planned = plannedDelivery();
        CarrierAssignmentRequest carrier = new CarrierAssignmentRequest();
        carrier.setDriverName("Ahmet Yılmaz");
        carrier.setDriverTcId("12345678901");
        carrier.setDriverPhone("05551234567");
        carrier.setVehiclePlate("51 ATS 303");

        Throwable failure = during(() -> close(planned), () -> transferService.assignCarrier(planned, carrier));

        assertThat(failure).isNull();
        assertDeliveredOnce(planned);
        assertThat(reload(planned).getDriverName()).isEqualTo("Ahmet Yılmaz");
    }

    @Test
    @DisplayName("Kapanırken eşleştirilen müşteri kaydedilir, teslimat kapalı kalır")
    void linkingACustomerKeepsTheDeliveryClosed() throws Exception {
        Long planned = plannedDelivery();

        Throwable failure = during(() -> close(planned), () -> transferService.linkCustomer(planned, ayse.getId()));

        assertThat(failure).isNull();
        assertDeliveredOnce(planned);
        assertThat(reload(planned).getCustomerId()).isEqualTo(ayse.getId());
    }

    @Test
    @DisplayName("Kapanırken silme talebi reddedilirse teslimat kapalı kalır")
    void rejectingADeleteRequestKeepsTheDeliveryClosed() throws Exception {
        Long planned = plannedDelivery();
        jdbc.update("UPDATE stock_transfers SET approval_status = 'PENDING', delete_request = TRUE WHERE id = ?", planned);

        Throwable failure = during(() -> close(planned), () -> transferService.rejectTransferStart(planned, "Gerek yok"));

        assertThat(failure).isNull();
        assertDeliveredOnce(planned);
        assertThat(reload(planned).getApprovalStatus()).isEqualTo(TransferApprovalStatus.REJECTED);
    }

    @Test
    @DisplayName("Hatırlatma taraması sürerken kapanan teslimat kapalı kalır")
    void theReminderSweepKeepsTheDeliveryClosed() throws Exception {
        Long planned = deliveryDueTomorrow();
        AtomicReference<Future<Throwable>> closing = new AtomicReference<>();
        // Bildirim, taramanın planı okuması ile damgayı yazması arasında gider.
        doAnswer(call -> {
            NotificationRequest notice = call.getArgument(0);
            if (planned.equals(notice.getEntityId())
                    && NotificationMessages.DELIVERY_REMINDER_TITLE.equals(notice.getTitle())) {
                closing.set(start(() -> close(planned)));
                giveHeadStart(closing.get());
            }
            return null;
        }).when(notificationService).create(any());

        reminderService.sweepAll();

        assertThat(closing.get()).as("hatırlatma gönderilmeliydi").isNotNull();
        assertThat(closing.get().get(30, TimeUnit.SECONDS)).as("kapatma hatası").isNull();
        assertDeliveredOnce(planned);
        assertThat(reload(planned).getReminderDayBeforeAt()).as("damga").isNotNull();
    }

    @Test
    @DisplayName("Taramadan önce kapanan teslimat için hatırlatma gitmez, kayıt değişmez")
    void aSweepThatWaitedForTheClosingSendsNothing() throws Exception {
        Long planned = deliveryDueTomorrow();

        Throwable failure = during(() -> close(planned), () -> reminderService.sweepOne(planned));

        assertThat(failure).isNull();
        assertDeliveredOnce(planned);
        assertThat(reload(planned).getReminderDayBeforeAt()).as("damga").isNull();
    }

    @Test
    @DisplayName("Onaylanıp yola çıkan transfer aynı anda reddedilemez")
    void rejectingCannotUndoAnApprovedStart() throws Exception {
        Long pending = pendingDelivery();
        jdbc.update("UPDATE stock_transfers SET approval_status = 'PENDING' WHERE id = ?", pending);

        Throwable refusal = during(() -> transferService.approveTransferStart(pending, null, null),
                () -> transferService.rejectTransferStart(pending, "Gerek yok"));

        assertOnTheRoad(pending);
        assertRefused(refusal, ErrorCode.INVALID_TRANSFER_STATUS);
    }

    @Test
    @DisplayName("Yola çıkan transfer aynı anda düzenlenip bekliyora dönemez")
    void updatingCannotUndoAStart() throws Exception {
        Long pending = pendingDelivery();
        StockTransfer update = new StockTransfer();
        update.setNotes("Kapıdan arayın");

        Throwable refusal = during(() -> transferService.startTransfer(pending),
                () -> transferService.updateTransfer(pending, update));

        assertOnTheRoad(pending);
        assertRefused(refusal, ErrorCode.ONLY_PENDING_CAN_BE_UPDATED);
    }

    // ─── Kurulum ─────────────────────────────────────────────────────────────

    private Long plannedDelivery() {
        return plan(null, warehouseA, washer.getProduct(), 2).transfer().getId();
    }

    /**
     * Planlı makbuz kesmek kendi taramasını arka planda başlatır ve bu testin taramasıyla yarışırdı;
     * bu yüzden yola çıkmış bir sevkiyata tarih elle yazılır.
     */
    private Long deliveryDueTomorrow() {
        Long id = pendingDelivery();
        transferService.startTransfer(id);
        jdbc.update("UPDATE stock_transfers SET scheduled_delivery_at = ? WHERE id = ?",
                LocalDateTime.now().plusDays(1), id);
        return id;
    }

    /** Transfer ekranından açılmış, henüz yola çıkmamış müşteri sevkiyatı. */
    private Long pendingDelivery() {
        StockTransfer transfer = new StockTransfer();
        transfer.setTransferType(TransferType.CUSTOMER_DELIVERY);
        transfer.setSourceWarehouse(warehouseA);
        transfer.setCustomerFullName("Fatma Demir");
        transfer.setCustomerPhone("05001234567");
        transfer.setCustomerAddress("Kale Mah. Niğde");
        transfer.setDriverName("Ahmet Yılmaz");
        transfer.setDriverTcId("12345678901");
        transfer.setDriverPhone("05551234567");
        transfer.setVehiclePlate("51 ATS 303");
        transfer.setTransferDate(LocalDateTime.now());
        StockTransferItem item = new StockTransferItem();
        item.setProduct(washer.getProduct());
        item.setStockId(washer.getId());
        item.setQuantity(2);
        transfer.addItem(item);
        return transferService.createTransfer(transfer).getId();
    }

    private void close(Long transferId) {
        handoverService.completeScheduledDelivery(transferId, null, "Ayşe Yılmaz", null, null, null, "admin");
    }

    /**
     * {@code first} işini yapıp henüz kaydetmemişken {@code second} başlar; {@code first} sonra kaydedilir.
     *
     * @return ikinci işlemin hatası, yoksa {@code null}
     */
    private Throwable during(Runnable first, Runnable second) throws Exception {
        AtomicReference<Future<Throwable>> waiting = new AtomicReference<>();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            first.run();
            waiting.set(start(second));
            giveHeadStart(waiting.get());
        });
        return waiting.get().get(30, TimeUnit.SECONDS);
    }

    private Future<Throwable> start(Runnable job) {
        SecurityContext admin = SecurityContextHolder.getContext();
        return colleague.submit(() -> {
            SecurityContextHolder.setContext(admin);
            try {
                job.run();
                return null;
            } catch (RuntimeException e) {
                return e;
            }
        });
    }

    private static void giveHeadStart(Future<Throwable> job) {
        try {
            job.get(HEAD_START_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Beklenen: iş, bu işlemin tuttuğu kilidi bekliyor.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    private StockTransfer reload(Long transferId) {
        return transferService.getTransferByIdOrThrow(transferId);
    }

    private void assertDeliveredOnce(Long transferId) {
        StockTransfer transfer = reload(transferId);
        assertThat(transfer.getStatus()).as("teslim edilen planın durumu").isEqualTo(TransferStatus.COMPLETED);
        assertThat(transfer.getCompletedDate()).as("tamamlanma tarihi").isNotNull();
        assertStock(3, 0);
    }

    private void assertOnTheRoad(Long transferId) {
        assertThat(reload(transferId).getStatus()).as("yola çıkan transferin durumu").isEqualTo(TransferStatus.IN_TRANSIT);
        assertStock(5, 2);
    }

    private void assertStock(int quantity, int reserved) {
        assertThat(stockRepository.findById(washer.getId()).orElseThrow())
                .as("adet, rezerve")
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private static void assertRefused(Throwable refusal, ErrorCode expected) {
        assertThat(refusal).isInstanceOfSatisfying(WarehouseManagementException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
