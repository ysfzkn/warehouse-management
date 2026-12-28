package com.warehouse.service;

import com.warehouse.controller.AdminOrderController;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.dto.admin.OrderStatusUpdateRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStatusHistory;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.PaymentTransaction;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.PaymentProvider;
import com.warehouse.enums.PaymentStatus;
import com.warehouse.enums.TransferReturnOrderOutcome;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.enums.TransferType;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.PaymentTransactionRepository;
import com.warehouse.service.cargo.CargoApiService;
import com.warehouse.service.notification.NotificationDispatchService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Siparişin durumu, malının gerçekte nerede olduğunu göstermeli.
 *
 * <p>Siparişin tek adedi çıksa bile bütün sipariş "Teslim Edildi" oluyordu; servise verilen mal da
 * müşteriye ulaşmış sayılıyor, kapıda ödeme ise hiç kapanmıyordu.</p>
 */
class LinkedOrderProgressTest extends OrderReservationFixture {

    private static final String SHIPMENT = "STOCK_TRANSFER";

    @Autowired private DeliveryReceiptService receiptService;
    @Autowired private AdminOrderController adminOrders;
    @Autowired private OrderStatusHistoryRepository historyRepository;
    @Autowired private PaymentTransactionRepository paymentRepository;

    @MockBean private NotificationDispatchService customerNotifications;
    @MockBean private CargoApiService cargo;

    // ─── Şimdi çıkan mal ─────────────────────────────────────────────────────

    @Test
    @DisplayName("Tamamı servise verilen sipariş Kargoda olur; ne teslim sayılır ne kargo açılır")
    void immediateHandoverMovesTheOrderToShipped() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 2));
        PaymentTransaction payment = payAtTheDoor(order);

        handOver(order, fridge, 2);

        assertThat(moves(order)).containsExactly("PAID>PREPARING", "PREPARING>SHIPPED");
        assertThat(history(order)).extracting(OrderStatusHistory::getChangeSource).containsOnly(SHIPMENT);
        assertThat(reload(order).getActualDeliveryDate()).isNull();
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.INITIATED);
        assertStock(fridge, 3, 0);
        verify(cargo, never()).createShipmentForOrder(any());
        verifyNoInteractions(customerNotifications);
    }

    @Test
    @DisplayName("Bir kısmı çıkan siparişin durumu değişmez, geçmişinde çıkış görünür")
    void partialHandoverLeavesTheOrderWhereItWas() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));

        handOver(order, fridge, 1);

        assertThat(moves(order)).containsExactly("PREPARING>PREPARING");
        assertThat(history(order).get(0).getNote()).contains("bir kısmı").contains("servise");
        assertThat(statusOf(order)).isEqualTo(OrderStatus.PREPARING);
        assertStock(fridge, 4, 2);

        handOver(order, fridge, 2);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);
        assertStock(fridge, 2, 0);
    }

    // ─── Teslim onayı ────────────────────────────────────────────────────────

    @Test
    @DisplayName("Makbuzda teslim onayı siparişi teslim eder ve kapıda ödemeyi kapatır")
    void confirmingTheReceiptDeliversTheOrderAndSettlesDoorPayment() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 2));
        PaymentTransaction payment = payAtTheDoor(order);
        Long receipt = handOver(order, fridge, 2);

        confirm(receipt);
        confirm(receipt);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(moves(order)).containsExactly("PREPARING>SHIPPED",
                "PAYMENT_INITIATED>PAYMENT_SUCCESS", "SHIPPED>DELIVERED");
        assertThat(reload(order).getActualDeliveryDate()).isEqualTo(LocalDate.now());
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCESS);
        assertStock(fridge, 3, 0);
        verifyNoInteractions(customerNotifications);
    }

    @Test
    @DisplayName("Bir kısmı hâlâ ayrılmış sipariş, çıkan kısmın teslim onayıyla teslim edilmiş olmaz")
    void confirmingAPartialReceiptLeavesTheOrderOpen() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);

        confirm(receipt);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.PREPARING);
        assertStock(fridge, 4, 2);
    }

    @Test
    @DisplayName("İki makbuzla çıkan sipariş, ikisi de teslim onaylanınca teslim edilmiş olur")
    void everyReceiptMustBeConfirmed() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long first = handOver(order, fridge, 1);
        Long second = handOver(order, fridge, 2);

        confirm(second);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);

        confirm(first);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    @DisplayName("Aynı anda onaylanan son iki makbuz siparişi bir kez teslim eder")
    void simultaneousConfirmationsDeliverTheOrderOnce() throws Exception {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long first = handOver(order, fridge, 1);
        Long second = handOver(order, fridge, 2);
        CountDownLatch start = new CountDownLatch(1);

        List<CompletableFuture<Void>> running = List.of(first, second).stream()
                .map(id -> CompletableFuture.runAsync(() -> {
                    awaitQuietly(start);
                    confirm(id);
                })).toList();
        start.countDown();
        for (CompletableFuture<Void> job : running) job.get(20, TimeUnit.SECONDS);

        assertThat(moves(order)).filteredOn("SHIPPED>DELIVERED"::equals).hasSize(1);
    }

    @Test
    @DisplayName("Malı tamamen geri dönmüş makbuzun onayı beklenmez")
    void aFullyReturnedReceiptIsNotWaitedFor() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        Long failed = handOver(order, fridge, 1);
        giveBack(failed, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        Long resent = handOver(order, fridge, 1);

        confirm(resent);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertStock(fridge, 4, 0);
    }

    @Test
    @DisplayName("Makbuzsuz tamamlanmış sıradan transfer teslim edilmiş sayılır")
    void aCompletedTransferWithoutAReceiptDoesNotBlockTheOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        transferService.completeTransfer(transfer(order, fridge, 1), null);
        Long rest = handOver(order, fridge, 2);

        confirm(rest);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    // ─── İleri tarihli çıkış ─────────────────────────────────────────────────

    @Test
    @DisplayName("İleri tarihli çıkış oluşturmak siparişi ilerletmez")
    void creatingAPlannedDeliveryDoesNotMoveTheOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 2));

        plan(order, warehouseA, fridge.getProduct(), 2);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.PREPARING);
        assertThat(history(order)).isEmpty();
    }

    @Test
    @DisplayName("Kapatılan ileri tarihli teslimat siparişi teslim eder ve kapıda ödemeyi kapatır")
    void closingAPlannedDeliveryDeliversTheOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 2));
        PaymentTransaction payment = payAtTheDoor(order);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();

        close(planned);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(moves(order)).containsExactly("PAYMENT_INITIATED>PAYMENT_SUCCESS",
                "PREPARING>SHIPPED", "SHIPPED>DELIVERED");
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCESS);
        assertStock(fridge, 3, 0);
        verify(cargo, never()).createShipmentForOrder(any());
    }

    @Test
    @DisplayName("Plan açıkken panelden teslim edilen siparişin malı, plan kapanınca ikinci kez düşmez")
    void orderDeliveredFromThePanelIsNotDeductedAgainWhenThePlanCloses() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 2));
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        List<String> before = moves(order);

        close(planned);

        assertStock(fridge, 3, 0);
        assertThat(moves(order)).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = OrderStatus.class,
            names = {"CANCELLED", "RETURN_REQUESTED", "RETURNED", "REFUNDED", "DELIVERED"})
    @DisplayName("Başka yoldan kapanan siparişin durumunu ne planın kapanması ne teslim onayı değiştirir")
    void aStatusSetByAnotherPathIsNotOverwritten(OrderStatus status) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order planned = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        Order handedOver = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        Long planId = plan(planned, warehouseA, fridge.getProduct(), 1).transfer().getId();
        Long receiptId = handOver(handedOver, fridge, 1);
        for (Order order : List.of(planned, handedOver)) {
            jdbc.update("UPDATE orders SET status = ? WHERE id = ?", status.name(), order.getId());
        }

        close(planId);
        confirm(receiptId);

        assertThat(statusOf(planned)).isEqualTo(status);
        assertThat(statusOf(handedOver)).isEqualTo(status);
    }

    // ─── Sıradan transfer ────────────────────────────────────────────────────

    @Test
    @DisplayName("Sıradan transferle siparişin bir kısmı giderse sipariş teslim edilmiş olmaz")
    void partialOrdinaryTransferNoLongerDeliversTheWholeOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long first = transfer(order, fridge, 1);

        transferService.startTransfer(first);
        assertThat(statusOf(order)).as("yola çıkınca").isEqualTo(OrderStatus.PREPARING);
        transferService.completeTransfer(first, null);
        assertThat(statusOf(order)).as("tamamlanınca").isEqualTo(OrderStatus.PREPARING);
        assertThat(history(order)).extracting(OrderStatusHistory::getNote).hasSize(2)
                .allSatisfy(note -> assertThat(note).contains("bir kısmı"));
        assertStock(fridge, 4, 2);

        Long rest = transfer(order, fridge, 2);
        transferService.startTransfer(rest);
        assertThat(statusOf(order)).as("kalanı yola çıkınca").isEqualTo(OrderStatus.SHIPPED);
        transferService.completeTransfer(rest, null);
        assertThat(statusOf(order)).as("kalanı tamamlanınca").isEqualTo(OrderStatus.DELIVERED);
        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Servise verilip tamamı dönen sipariş, teslim edilmiş görünmeden iade edilir")
    void anOrderHandedToTheServiceCanBeReturned() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        Long receipt = handOver(order, fridge, 1);

        giveBack(receipt, 1, TransferReturnOrderOutcome.RETURN_ORDER);

        assertThat(moves(order)).containsExactly("PREPARING>SHIPPED",
                "SHIPPED>RETURN_REQUESTED", "RETURN_REQUESTED>RETURNED");
        assertStock(fridge, 5, 0);
    }

    // ─── Kalanı panelden teslim edilen siparişin makbuzu artırılırsa ─────────

    @ParameterizedTest(name = "1 adetlik makbuz {0} adede çıkar, stok {1}")
    @CsvSource({"2, 2, 2", "3, 2, 3", "4, 1, 3"})
    @DisplayName("Panelden teslimde düşen adet, makbuz artırılınca ikinci kez düşmez")
    void raisingAReceiptAfterThePanelDeliveredTheRestDeductsOnce(int raisedTo, int stockLeft, int ofTheOrder) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        deliverFromPanel(order);
        assertStock(fridge, 2, 0);

        raise(receipt, fridge, raisedTo);

        assertStock(fridge, stockLeft, 0);
        assertThat(orderQuantity(receipt)).isEqualTo(ofTheOrder);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    @DisplayName("Panelden teslimden sonra artırılan makbuzun iadesi malı bir kez geri koyar")
    void returningARaisedReceiptPutsTheGoodsBackOnce() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        deliverFromPanel(order);
        raise(receipt, fridge, 3);

        giveBack(receipt, 3, TransferReturnOrderOutcome.KEEP_ORDER);

        assertStock(fridge, 5, 3);
        assertThat(openUnits(order)).isEqualTo(3);
    }

    @Test
    @DisplayName("Kapanmış siparişte de yalnızca artan adet siparişin tesliminden sayılır")
    void raisingAReceiptOfARefundedOrderDoesNotGiveGoodsBack() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        deliverFromPanel(order);
        jdbc.update("UPDATE orders SET status = 'REFUNDED' WHERE id = ?", order.getId());

        raise(receipt, fridge, 2);

        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Panelden teslimde düşen adet açık bir plana söz verildiyse, artan makbuz onu kullanmaz")
    void raisingAReceiptLeavesTheUnitsPromisedToAnOpenPlan() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        assertStock(fridge, 7, 0);

        raise(receipt, fridge, 3);
        assertStock(fridge, 5, 0);

        close(planned);
        assertStock(fridge, 5, 0);
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    private Long handOver(Order order, Stock stock, int quantity) {
        return handOver(order, null, stock.getWarehouse(), stock.getProduct(), quantity).transfer().getId();
    }

    private void confirm(Long transferId) {
        receiptService.confirmDelivery(transferId, null, "Ayşe Yılmaz", null, null, "admin");
    }

    private void close(Long transferId) {
        handoverService.completeScheduledDelivery(transferId, null, "Ayşe Yılmaz", null, null, "admin");
    }

    /** Taşıyıcısı belli, transfer ekranından açılan sıradan müşteri sevkiyatı. */
    private Long transfer(Order order, Stock stock, int quantity) {
        Product product = stock.getProduct();
        StockTransfer transfer = new StockTransfer();
        transfer.setSourceWarehouse(stock.getWarehouse());
        transfer.setTransferType(TransferType.CUSTOMER_DELIVERY);
        transfer.setCustomerFullName("Ayşe Yılmaz");
        transfer.setCustomerPhone("05559876543");
        transfer.setCustomerAddress("Kale Mah. Niğde");
        transfer.setDriverName("Ahmet Yılmaz");
        transfer.setDriverTcId("12345678901");
        transfer.setDriverPhone("05551234567");
        transfer.setVehiclePlate("51 ATS 303");
        transfer.setOrderId(order.getId());
        transfer.setTransferDate(LocalDateTime.now());
        StockTransferItem item = new StockTransferItem();
        item.setProduct(product);
        item.setQuantity(quantity);
        transfer.addItem(item);
        return transferService.createTransfer(transfer).getId();
    }

    private void raise(Long transferId, Stock stock, int quantity) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setStockId(stock.getId());
        line.setProductId(stock.getProduct().getId());
        line.setQuantity(quantity);
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(stock.getWarehouse().getId());
        request.setItems(List.of(line));
        request.setReason("eksik yazılmış");
        handoverService.editContents(transferId, request, "admin");
    }

    private void giveBack(Long transferId, int quantity, TransferReturnOrderOutcome outcome) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT id FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, transferId));
        line.setQuantity(quantity);
        TransferReturnRequest request = new TransferReturnRequest();
        // Aynı saat vuruşunda girilen iade, yuvarlanan çıkış saatinden önce görünebilir.
        request.setReturnedAt(LocalDateTime.now().plusSeconds(1));
        request.setReason(TransferReturnReason.UNDELIVERED);
        request.setOrderOutcome(outcome);
        request.setItems(List.of(line));
        transferService.recordReturn(transferId, request);
    }

    /** Panelde "Hazırlanıyor" siparişi önce "Kargoda", sonra "Teslim Edildi" yapar. */
    private void deliverFromPanel(Order order) {
        for (OrderStatus status : List.of(OrderStatus.SHIPPED, OrderStatus.DELIVERED)) {
            OrderStatusUpdateRequest request = new OrderStatusUpdateRequest();
            request.setStatus(status);
            adminOrders.updateStatus(order.getId(), request);
        }
    }

    private PaymentTransaction payAtTheDoor(Order order) {
        jdbc.update("UPDATE orders SET payment_method = 'DOOR_CASH' WHERE id = ?", order.getId());
        PaymentTransaction payment = new PaymentTransaction();
        payment.setOrder(order);
        payment.setIdempotencyKey("kapi-" + System.nanoTime());
        payment.setPaymentProvider(PaymentProvider.DOOR_PAYMENT);
        payment.setStatus(PaymentStatus.INITIATED);
        payment.setAmount(order.getGrandTotal());
        return paymentRepository.save(payment);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    private void assertStock(Stock stock, int quantity, int reserved) {
        assertThat(stockRepository.findById(stock.getId()).orElseThrow())
                .as("stok satırı %s: adet, rezerve", stock.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private Order reload(Order order) {
        return orderRepository.findById(order.getId()).orElseThrow();
    }

    private OrderStatus statusOf(Order order) {
        return reload(order).getStatus();
    }

    private PaymentStatus statusOf(PaymentTransaction payment) {
        return paymentRepository.findById(payment.getId()).orElseThrow().getStatus();
    }

    private List<OrderStatusHistory> history(Order order) {
        return historyRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .sorted(Comparator.comparing(OrderStatusHistory::getId)).toList();
    }

    private List<String> moves(Order order) {
        return history(order).stream().map(row -> row.getOldStatus() + ">" + row.getNewStatus()).toList();
    }

    private int openUnits(Order order) {
        return allocationRepository.findByOrderId(order.getId()).stream()
                .mapToInt(OrderStockAllocation::remaining).sum();
    }

    private int orderQuantity(Long transferId) {
        return jdbc.queryForObject("SELECT order_quantity FROM stock_transfer_items WHERE stock_transfer_id = ?",
                Integer.class, transferId);
    }
}
