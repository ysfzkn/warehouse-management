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
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.PaymentProvider;
import com.warehouse.enums.PaymentStatus;
import com.warehouse.enums.TransferReturnOrderOutcome;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.enums.TransferType;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.PaymentTransactionRepository;
import com.warehouse.service.cargo.CargoApiService;
import com.warehouse.service.notification.NotificationDispatchService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    @Test
    @DisplayName("Reddedilen ve onay bekleyen transfer hiç yola çıkmadı; teslim onayı onları beklemez")
    void shipmentsThatNeverLeftAreNotWaitedFor() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 2));
        PaymentTransaction payment = payAtTheDoor(order);
        actAs("STOCK_OUT");
        Long rejected = transfer(order, fridge, 1);
        transfer(order, fridge, 1);
        actAs("ADMIN");
        transferService.rejectTransferStart(rejected, "depo makbuzuyla çıkacak");
        Long receipt = handOver(order, fridge, 2);

        confirm(receipt);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCESS);
    }

    @ParameterizedTest(name = "silinerek: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Teslimi bekleten sevkiyat iptal edilince ya da silinince sipariş teslim edilmiş olur")
    void removingTheLastBlockerDeliversTheOrder(boolean byDeleting) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Stock gift = stock(product("Kettle"), warehouseA, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        Long extra = transfer(order, gift, 1);
        transferService.startTransfer(extra);
        confirm(handOver(order, fridge, 1));
        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);

        if (byDeleting) transferService.deleteTransfer(extra, "kod");
        else transferService.cancelTransfer(extra, "vazgeçildi");

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertStock(gift, 5, 0);
    }

    @Test
    @DisplayName("Siparişin malını taşıyan sevkiyat iptal edilince sipariş teslim edilmiş sayılmaz")
    void cancellingAShipmentThatCarriesTheOrderDoesNotDeliverIt() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        confirm(handOver(order, fridge, 1));
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();

        transferService.cancelTransfer(planned, "vazgeçildi");

        assertThat(statusOf(order)).isEqualTo(OrderStatus.PREPARING);
        assertStock(fridge, 4, 2);
    }

    // ─── Makbuz düzeltmesi ───────────────────────────────────────────────────

    @Test
    @DisplayName("Teslim onaylı makbuz siparişin tamamına düzeltilince sipariş teslim edilmiş olur")
    void raisingAConfirmedReceiptToTheWholeOrderDeliversIt() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        PaymentTransaction payment = payAtTheDoor(order);
        Long receipt = handOver(order, fridge, 1);
        confirm(receipt);

        raise(receipt, fridge, 2);
        assertThat(statusOf(order)).as("bir adet hâlâ ayrılmış").isEqualTo(OrderStatus.PREPARING);
        raise(receipt, fridge, 3);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCESS);
        assertStock(fridge, 2, 0);
        verify(cargo, never()).createShipmentForOrder(any());
    }

    @Test
    @DisplayName("Onaysız makbuz siparişin tamamına düzeltilince Kargoda olur; azaltmak geri almaz")
    void raisingAnUnconfirmedReceiptToTheWholeOrderShipsIt() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);

        raise(receipt, fridge, 3);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);

        raise(receipt, fridge, 2);
        assertThat(statusOf(order)).as("azaltılınca").isEqualTo(OrderStatus.SHIPPED);
        assertStock(fridge, 3, 1);

        raise(receipt, fridge, 3);
        confirm(receipt);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    // ─── Yetki ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Stok giriş rolü siparişe bağlı sevkiyatı kapatamaz; bağsız sevkiyatta eskisi gibi")
    void stockInCannotDeliverAnOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        PaymentTransaction payment = payAtTheDoor(order);
        Long linked = transfer(order, fridge, 1);
        Long unlinked = transfer(null, fridge, 1);
        transferService.startTransfer(linked);
        actAs("STOCK_IN");

        assertThatThrownBy(() -> transferService.completeTransfer(linked, null)).satisfies(this::isUnauthorized);
        assertThatThrownBy(() -> transferService.cancelTransfer(linked, "yok")).satisfies(this::isUnauthorized);
        transferService.completeTransfer(unlinked, null);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.INITIATED);
        assertStock(fridge, 4, 1);

        actAs("STOCK_OUT");
        transferService.completeTransfer(linked, null);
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
    @DisplayName("Plan kapanırken servisteki makbuz onaysızsa sipariş onu bekler, para alınmış sayılmaz")
    void closingThePlanWaitsForAnEarlierUnconfirmedReceipt() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        PaymentTransaction payment = payAtTheDoor(order);
        Long receipt = handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();

        close(planned);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.INITIATED);
        assertThat(history(order)).last().satisfies(row ->
                assertThat(row.getNote()).contains("teslim onayı bekleniyor"));

        confirm(receipt);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCESS);
        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Plan önce kapanır, makbuz sonra kesilirse de sipariş makbuzun onayını bekler")
    void theOppositeOrderOfEventsEndsTheSame() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        close(plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId());
        Long receipt = handOver(order, fridge, 1);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);

        confirm(receipt);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    @DisplayName("Siparişte olmayan ürünün transferi, servisteki malı teslim edilmiş yapmaz")
    void aTransferOfAnotherProductDoesNotDeliverTheOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Stock gift = stock(product("Kettle"), warehouseA, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 1));
        PaymentTransaction payment = payAtTheDoor(order);
        Long receipt = handOver(order, fridge, 1);

        transferService.completeTransfer(transfer(order, gift, 1), null);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.INITIATED);
        confirm(receipt);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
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

    @ParameterizedTest(name = "sipariş {0}")
    @EnumSource(value = OrderStatus.class, names = {"DELIVERED", "REFUNDED"})
    @DisplayName("Yanlışlıkla artırılan makbuz geri azaltılınca olmayan mal stoğa girmez")
    void raisingAndLoweringAReceiptCreatesNoGoods(OrderStatus status) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        deliverFromPanel(order);
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", status.name(), order.getId());

        for (int round = 0; round < 2; round++) {
            raise(receipt, fridge, 3);
            assertStock(fridge, 2, 0);
            raise(receipt, fridge, 1);
            assertStock(fridge, 2, 0);
        }

        // Dördüncü adet siparişin değil: çıkınca düşer, düzeltilince geri gelir.
        raise(receipt, fridge, 4);
        assertStock(fridge, 1, 0);
        raise(receipt, fridge, 3);
        assertStock(fridge, 2, 0);
        raise(receipt, fridge, 1);
        assertStock(fridge, 2, 0);
        assertThat(orderQuantity(receipt)).isEqualTo(1);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Artırılmış makbuz silinince yalnızca kendi çıkardığı adet geri gelir")
    void deletingARaisedReceiptGivesBackOnlyItsOwnUnits() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 4);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 4));
        Long receipt = handOver(order, fridge, 1);
        handOver(order, fridge, 1);
        deliverFromPanel(order);
        assertStock(fridge, 6, 0);
        raise(receipt, fridge, 3);
        assertStock(fridge, 6, 0);

        transferService.deleteTransfer(receipt, "kod");

        assertStock(fridge, 7, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Panelden teslimden sonra kapanan plan silinince stoğa mal eklenmez")
    void deletingAPlanThatDeductedNothingGivesNothingBack() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        close(planned);
        assertStock(fridge, 7, 0);

        transferService.deleteTransfer(planned, "kod");

        assertStock(fridge, 7, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Siparişin düşürdüğü adedi taşıyan makbuza başka ürün eklenince geri gelen mal ayrılmış kalır")
    void addingAProductKeepsTheReturnedUnitReserved() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Stock kettle = stock(product("Kettle"), warehouseA, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        close(planned);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(fridge, 3, 1);

        edit(planned, warehouseA, line(fridge, 2), line(kettle, 1));

        assertStock(fridge, 3, 1);
        assertStock(kettle, 4, 0);
        assertThat(openUnits(order)).isEqualTo(1);

        // Artan adet geri gelen maldır: siparişin payı kapanır, stoktan bir kez düşer.
        edit(planned, warehouseA, line(fridge, 3), line(kettle, 1));
        assertStock(fridge, 2, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Panelden teslimden sonra artırılan makbuzun düzeltilmesi, azaltılan öbür makbuzun payını kapatmaz")
    void editingARaisedReceiptLeavesTheShareOfALoweredOne() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 5);
        Stock kettle = stock(product("Kettle"), warehouseA, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 5));
        Long raised = handOver(order, fridge, 1);
        Long lowered = handOver(order, fridge, 2);
        deliverFromPanel(order);
        raise(raised, fridge, 3);
        raise(lowered, fridge, 1);
        assertStock(fridge, 6, 1);

        edit(raised, warehouseA, line(fridge, 3), line(kettle, 1));

        assertStock(fridge, 6, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Panelden teslimde düşen plan, sonradan geri gelen makbuzun malını kapanırken almaz")
    void closingADeliveredPlanLeavesTheReturnedUnitReserved() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        assertStock(fridge, 2, 0);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(fridge, 3, 1);

        close(planned);

        assertStock(fridge, 3, 1);
        assertThat(openUnits(order)).isEqualTo(1);

        // Geri gelen adet yeniden gönderilebilir ve stoktan bir kez düşer.
        handOver(order, fridge, 1);
        assertStock(fridge, 2, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Geri gelen mal, panelden teslim edilmiş plan hâlâ açıkken de yeniden gönderilebilir")
    void aReturnedUnitCanLeaveWhileTheDeliveredPlanIsOpen() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);

        handOver(order, fridge, 1);
        assertStock(fridge, 2, 0);
        close(planned);

        assertStock(fridge, 2, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Panelden teslimden ve iadeden sonra açılan plan geri gelen malı stoktan düşer")
    void aPlanMadeAfterTheReturnStillDeducts() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        deliverFromPanel(order);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 1).transfer().getId();
        assertStock(fridge, 3, 1);

        close(planned);

        assertStock(fridge, 2, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Panelden teslim edilen siparişin planı iptal edilince düşen adet sahipsiz sayılır")
    void cancellingADeliveredPlanFreesTheUnitsItWasPromised() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 3));
        Long receipt = handOver(order, fridge, 1);
        Long planned = plan(order, warehouseA, fridge.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        assertStock(fridge, 7, 0);

        transferService.cancelTransfer(planned, "yanlış açılmış");
        assertThat(jdbc.queryForMap("SELECT order_quantity, deducted_by_order FROM stock_transfer_items "
                + "WHERE stock_transfer_id = ?", planned).values()).containsExactly(0, 0);
        raise(receipt, fridge, 3);

        assertStock(fridge, 7, 0);
    }

    @Test
    @DisplayName("Emanet depoda iki satırlı makbuzun satır sırası değişince stok satırlar arasında kaymaz")
    void reorderingLinesDoesNotMoveStockBetweenRows() {
        Product product = product("Buzdolabı");
        jdbc.update("UPDATE warehouses SET warehouse_type = 'EMANET_DEPO' WHERE id = ?", warehouseA.getId());
        // Sahibi yazılmadan ikinci satır açılamaz: ürünün depoda tek sahipsiz satırı olabilir.
        Stock ofAyse = stock(product, warehouseA, 5, 2);
        jdbc.update("UPDATE stocks SET customer_name = 'Ayşe Yılmaz' WHERE id = ?", ofAyse.getId());
        Stock ofMehmet = stock(product, warehouseA, 5, 0);
        jdbc.update("UPDATE stocks SET customer_name = 'Mehmet Kaya' WHERE id = ?", ofMehmet.getId());
        Stock kettle = stock(product("Kettle"), warehouseA, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(ofAyse, 2));
        Long receipt = handOverRow(order, ofAyse, 1);
        deliverFromPanel(order);
        edit(receipt, warehouseA, line(ofAyse, 2), line(ofMehmet, 1));
        assertStock(ofAyse, 3, 0);
        assertStock(ofMehmet, 4, 0);

        edit(receipt, warehouseA, line(ofMehmet, 1), line(ofAyse, 2), line(kettle, 1));

        assertStock(ofAyse, 3, 0);
        assertStock(ofMehmet, 4, 0);
        assertStock(kettle, 4, 0);
    }

    @ParameterizedTest(name = "sipariş {0}")
    @EnumSource(value = OrderStatus.class, names = {"DELIVERED", "REFUNDED"})
    @DisplayName("Deposu değişirken azaltılan makbuzda önce siparişin düşürdüğü adet silinir")
    void loweringWhileChangingTheWarehouseCreatesNoGoods(OrderStatus status) {
        Product product = product("Buzdolabı");
        Stock inA = stock(product, warehouseA, 5, 2);
        Stock inB = stock(product, warehouseB, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 2));
        Long receipt = handOver(order, inA, 1);
        deliverFromPanel(order);
        raise(receipt, inA, 2);
        assertStock(inA, 3, 0);
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", status.name(), order.getId());

        edit(receipt, warehouseB, line(inB, 1));

        assertStock(inA, 4, 0);
        assertStock(inB, 4, 0);
        assertThat(openUnits(order)).isZero();
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    private void actAs(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role.toLowerCase(Locale.ROOT), "pw", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private void isUnauthorized(Throwable error) {
        assertThat(error).isInstanceOfSatisfying(WarehouseManagementException.class, refused ->
                assertThat(refused.getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED_ACTION));
    }

    private Long handOver(Order order, Stock stock, int quantity) {
        return handOver(order, null, stock.getWarehouse(), stock.getProduct(), quantity).transfer().getId();
    }

    private void confirm(Long transferId) {
        receiptService.confirmDelivery(transferId, null, "Ayşe Yılmaz", null, null, "admin");
    }

    private void close(Long transferId) {
        handoverService.completeScheduledDelivery(transferId, null, "Ayşe Yılmaz", null, null, null, "admin");
    }

    private Long handOverRow(Order order, Stock row, int quantity) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(row.getWarehouse().getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setOrderId(order.getId());
        request.setItems(List.of(line(row, quantity)));
        return handoverService.handOver(request, "admin").transfer().getId();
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
        transfer.setOrderId(order == null ? null : order.getId());
        transfer.setTransferDate(LocalDateTime.now());
        StockTransferItem item = new StockTransferItem();
        item.setProduct(product);
        item.setQuantity(quantity);
        transfer.addItem(item);
        return transferService.createTransfer(transfer).getId();
    }

    private void raise(Long transferId, Stock stock, int quantity) {
        edit(transferId, stock.getWarehouse(), line(stock, quantity));
    }

    private void edit(Long transferId, Warehouse source, ServiceHandoverRequest.Item... lines) {
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(source.getId());
        request.setItems(List.of(lines));
        request.setReason("eksik yazılmış");
        handoverService.editContents(transferId, request, "admin");
    }

    private static ServiceHandoverRequest.Item line(Stock stock, int quantity) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setStockId(stock.getId());
        line.setProductId(stock.getProduct().getId());
        line.setQuantity(quantity);
        return line;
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
