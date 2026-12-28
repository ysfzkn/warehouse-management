package com.warehouse.service;

import com.warehouse.controller.AdminOrderController;
import com.warehouse.dto.admin.OrderStatusUpdateRequest;
import com.warehouse.dto.payment.PaymentCallbackResult;
import com.warehouse.dto.payment.PaymentCaller;
import com.warehouse.dto.payment.PaymentInitResult;
import com.warehouse.dto.store.PlaceOrderRequest;
import com.warehouse.entity.BundleItem;
import com.warehouse.entity.Cart;
import com.warehouse.entity.CartItem;
import com.warehouse.entity.Category;
import com.warehouse.entity.Customer;
import com.warehouse.entity.CustomerAddress;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.PaymentTransaction;
import com.warehouse.entity.Product;
import com.warehouse.entity.ProductType;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.AddressType;
import com.warehouse.enums.CustomerStatus;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.PaymentProvider;
import com.warehouse.enums.PaymentStatus;
import com.warehouse.enums.ReturnReason;
import com.warehouse.enums.StockEventType;
import com.warehouse.job.BankTransferExpiryJob;
import com.warehouse.job.PaymentTimeoutJob;
import com.warehouse.repository.CartItemRepository;
import com.warehouse.repository.CartRepository;
import com.warehouse.repository.CategoryRepository;
import com.warehouse.repository.CustomerAddressRepository;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.repository.OrderItemRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.PaymentTransactionRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.WarehouseRepository;
import com.warehouse.service.cargo.CargoApiService;
import com.warehouse.service.cargo.CargoEventLedger;
import com.warehouse.service.cargo.CargoTrackingStatus;
import com.warehouse.service.notification.NotificationDispatchService;
import com.warehouse.service.payment.PaymentGateway;
import com.warehouse.service.payment.PaymentGatewayFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Siparişi kapatan her yol, ayrılan malın tamamını kendi stok satırlarına işlemeli.
 *
 * <p>Teslim, panelden iptal, ödeme zaman aşımı, havale süresi ve ödeme hatası rezerveyi ayrı
 * ayrı, kalemin tek stok satırına bakarak çözüyordu. İki depodan ayrılan siparişin öbür
 * deposunda, setlerin ise bütün üyelerinde rezerve sahipsiz kalıyordu.</p>
 *
 * <p>Sınıf bilerek {@code @Transactional} değil: işler kendi işlemini açıyor ve durum ile
 * stoğun birlikte yazıldığı ancak gerçekten kaydedilmiş veriyle görülür.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class OrderAllocationLifecycleTest {

    @Autowired private OrderAllocationService allocationService;
    @Autowired private OrderDeliveryService deliveryService;
    @Autowired private AdminOrderController adminOrders;
    @Autowired private CargoApiService cargoApiService;
    @Autowired private PaymentService paymentService;
    @Autowired private PaymentTimeoutJob paymentTimeoutJob;
    @Autowired private BankTransferExpiryJob bankTransferExpiryJob;
    @Autowired private CheckoutService checkoutService;
    @Autowired private ReturnRequestService returnService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private OrderStockAllocationRepository allocationRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CustomerAddressRepository addressRepository;
    @Autowired private CartRepository cartRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private PaymentTransactionRepository paymentRepository;
    @Autowired private JdbcTemplate jdbc;

    @MockBean private PaymentGatewayFactory gatewayFactory;
    @MockBean private NotificationDispatchService notificationDispatchService;
    @MockBean private NotificationService notificationService;
    @MockBean private EmailService emailService;
    @SpyBean private CargoEventLedger cargoEventLedger;

    private Category category;
    private Warehouse warehouseA;
    private Warehouse warehouseB;
    private Customer customer;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", "pw", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        category = new Category();
        category.setName("Pay Yaşam Döngüsü");
        category.setSlug("pay-dongu-" + System.nanoTime());
        category = categoryRepository.save(category);
        warehouseA = warehouse("Depo A");
        warehouseB = warehouse("Depo B");
        customer = customer();
    }

    @AfterEach
    void removeCommittedRows() {
        SecurityContextHolder.clearContext();
        String orders = "(SELECT id FROM orders WHERE customer_id = " + customer.getId() + ")";
        String products = "(SELECT id FROM products WHERE category_id = " + category.getId() + ")";
        String carts = "(SELECT id FROM carts WHERE customer_id = " + customer.getId() + ")";
        List.of("DELETE FROM stock_events WHERE product_id IN " + products,
                "DELETE FROM cargo_shipment_events WHERE order_id IN " + orders,
                "DELETE FROM payment_transactions WHERE order_id IN " + orders,
                "DELETE FROM order_status_history WHERE order_id IN " + orders,
                "DELETE FROM return_request_items WHERE return_request_id IN "
                        + "(SELECT id FROM return_requests WHERE order_id IN " + orders + ")",
                "DELETE FROM return_requests WHERE order_id IN " + orders,
                "DELETE FROM order_items WHERE order_id IN " + orders,
                "DELETE FROM orders WHERE customer_id = " + customer.getId(),
                "DELETE FROM cart_items WHERE cart_id IN " + carts,
                "DELETE FROM carts WHERE customer_id = " + customer.getId(),
                "DELETE FROM customer_addresses WHERE customer_id = " + customer.getId(),
                "DELETE FROM customers WHERE id = " + customer.getId(),
                "DELETE FROM stocks WHERE product_id IN " + products,
                "DELETE FROM bundle_items WHERE bundle_id IN " + products,
                "DELETE FROM products WHERE category_id = " + category.getId(),
                "DELETE FROM warehouses WHERE id IN (" + warehouseA.getId() + "," + warehouseB.getId() + ")",
                "DELETE FROM categories WHERE id = " + category.getId()).forEach(jdbc::execute);
    }

    // ─── Teslim ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Teslim her payı kendi deposundan düşer")
    void deliveryTakesEachShareFromItsOwnWarehouse() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Order order = placeSiteOrder(line(fridge, 5));
        moveTo(order, OrderStatus.SHIPPED);

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(inA, 0, 0);
        assertStock(inB, 0, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(eventsOf(order, StockEventType.QUANTITY_CHANGED))
                .containsExactlyInAnyOrder(tuple(inA.getId(), 3, 0), tuple(inB.getId(), 2, 0));
        assertThat(shares(order)).extracting(OrderStockAllocation::getShippedQuantity).containsExactly(3, 2);
    }

    @Test
    @DisplayName("Kargo firmasının teslim bildirimi de bütün payları düşer")
    void carrierDeliveryTakesEveryShare() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Order order = placeSiteOrder(line(fridge, 5));
        moveTo(order, OrderStatus.SHIPPED);

        carrierDelivers(order);

        assertStock(inA, 0, 0);
        assertStock(inB, 0, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    @DisplayName("Setin tesliminde üyelerin stoğu düşer")
    void deliveringABundleTakesItsMembers() {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock fridgeStock = stock(fridge, warehouseA, 10);
        Stock ovenStock = stock(oven, warehouseB, 10);
        Order order = placeSiteOrder(line(bundle(line(fridge, 1), line(oven, 2)), 2));
        moveTo(order, OrderStatus.SHIPPED);

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(fridgeStock, 8, 0);
        assertStock(ovenStock, 6, 0);
    }

    @Test
    @DisplayName("Teslim etkisi iki kez uygulanırsa stok bir kez düşer")
    void applyingDeliveryTwiceDeductsOnce() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        moveTo(order, OrderStatus.SHIPPED);

        deliveryService.applyDeliveredEffects(order, "system", "TEST");
        deliveryService.applyDeliveredEffects(order, "system", "TEST");

        assertStock(inA, 7, 0);
    }

    @ParameterizedTest(name = "eski sipariş: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Teslim iki yerden aynı anda gelirse stok bir kez düşer")
    void simultaneousDeliveriesDeductOnce(boolean oldOrder) throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, oldOrder ? 3 : 0);
        Order order = oldOrder ? oldOrder(OrderStatus.SHIPPED, fridge, 3, inA, Map.of())
                : placeSiteOrder(line(fridge, 3));
        CountDownLatch start = new CountDownLatch(1);
        Callable<Void> deliver = () -> {
            start.await();
            deliveryService.applyDeliveredEffects(order, "system", "TEST");
            return null;
        };

        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(deliver);
            var second = pool.submit(deliver);
            start.countDown();
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        }

        assertStock(inA, 7, 0);
        assertThat(shares(order)).hasSize(1);
    }

    @Test
    @DisplayName("Silinmiş stok satırı öbür payların teslimini durdurmaz")
    void aDeletedStockRowDoesNotStopTheOtherShares() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Order order = placeSiteOrder(line(fridge, 5));
        moveTo(order, OrderStatus.SHIPPED);
        stockRepository.deleteById(inA.getId());

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(inB, 0, 0);
        assertThat(shares(order)).as("silinen satırın payı da kapanır")
                .extracting(OrderStockAllocation::remaining).containsExactly(0, 0);
    }

    @Test
    @DisplayName("Payı kayıtsız eski sipariş kendi stok satırından düşer")
    void oldSingleRowOrderStillDeliversFromItsRow() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 4);
        Order order = oldOrder(OrderStatus.SHIPPED, fridge, 4, inA, Map.of());

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(inA, 6, 0);
    }

    @Test
    @DisplayName("Stok satırı bilinmeyen eski kalemin teslimi hareket kaydında görünür")
    void deliveringAnItemWithoutAStockRowStillLeavesATrace() {
        Product fridge = product("Buzdolabı");
        Order order = oldOrder(OrderStatus.SHIPPED, fridge, 4, null, Map.of());

        changeStatus(order, OrderStatus.DELIVERED);

        assertThat(jdbc.queryForList("SELECT source_detail FROM stock_events WHERE order_number = ?",
                String.class, order.getOrderNumber()))
                .containsExactly("Sipariş #" + order.getOrderNumber() + " teslim edildi (4 adet, stok kaydı yok)");
    }

    @Test
    @DisplayName("Kargo bildirimiyle teslim olan eski sipariş snapshot'taki bütün depolardan düşer")
    void oldOrderDeliveredByTheCarrierUsesItsSnapshotShares() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Stock inB = stock(fridge, warehouseB, 10, 2);
        Order order = oldOrder(OrderStatus.SHIPPED, fridge, 5, inA, twoWarehouses(inA, inB));

        carrierDelivers(order);

        assertStock(inA, 7, 0);
        assertStock(inB, 8, 0);
    }

    @Test
    @DisplayName("Teslim edilmeden iade istenen eski sipariş teslime dönünce stok düşer")
    void oldOrderReturnedToDeliveredWithoutEverBeingDeliveredDeducts() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 4);
        Order order = oldOrder(OrderStatus.SHIPPED, fridge, 4, inA, Map.of());
        changeStatus(order, OrderStatus.RETURN_REQUESTED);

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(inA, 6, 0);
    }

    @Test
    @DisplayName("İadesi reddedilen teslim edilmiş eski sipariş stoktan ikinci kez düşmez")
    void rejectingTheReturnOfADeliveredOldOrderDoesNotDeductAgain() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 6, 0);
        Order order = oldOrder(OrderStatus.DELIVERED, fridge, 4, inA, Map.of());
        jdbc.update("INSERT INTO order_status_history (order_id, old_status, new_status, change_source, created_at) "
                + "VALUES (?, 'SHIPPED', 'DELIVERED', 'ADMIN', CURRENT_TIMESTAMP)", order.getId());
        changeStatus(order, OrderStatus.RETURN_REQUESTED);

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(inA, 6, 0);
    }

    @Test
    @DisplayName("Teslim bildirimi işlenirken açılan iade talebi ezilmez, admin uyarılır")
    void carrierDeliveryDoesNotOverwriteAReturnRequestedMeanwhile() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        moveTo(order, OrderStatus.SHIPPED);
        whileTheCarrierNoticeIsRecorded(() -> changeStatus(order, OrderStatus.RETURN_REQUESTED));

        carrierDelivers(order);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.RETURN_REQUESTED);
        assertThat(timesDelivered(order)).isZero();
        assertStock(inA, 10, 3);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getCargoStatus())
                .as("kargo bilgisi yine de kaydedilir").isEqualTo("webservice_shipment_delivered");
        verify(notificationService).create(contains("sipariş durumu uymuyor"), anyString(),
                eq("ORDER"), eq(order.getId()));
        verify(notificationDispatchService, never())
                .notifyOrderStatusChange(any(), any(), eq("DELIVERED"), any(), any());
    }

    @Test
    @DisplayName("Teslim bildirimi işlenirken panelden teslim edilen sipariş ikinci kez teslim edilmez")
    void carrierDeliveryDoesNotRepeatADeliveryMadeMeanwhile() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        moveTo(order, OrderStatus.SHIPPED);
        whileTheCarrierNoticeIsRecorded(() -> changeStatus(order, OrderStatus.DELIVERED));

        carrierDelivers(order);

        assertThat(timesDelivered(order)).isEqualTo(1);
        verify(notificationDispatchService, times(1))
                .notifyOrderStatusChange(any(), any(), eq("DELIVERED"), any(), any());
        assertStock(inA, 7, 0);
    }

    @Test
    @DisplayName("Yolda bildirimi, o sırada değişen sipariş durumunu geri almaz")
    void aMovementNoticeDoesNotRevertAStatusChangedMeanwhile() {
        Order order = placeShippedOrder();
        whileTheCarrierNoticeIsRecorded(() -> changeStatus(order, OrderStatus.DELIVERED));

        carrierReports(order, CargoTrackingStatus.CargoStatus.IN_TRANSIT, null);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    @DisplayName("İlk gelen takip numarası hem siparişe hem kargo geçmişine yazılır")
    void theFirstTrackingNumberReachesTheOrderAndTheCargoHistory() {
        Order order = placeShippedOrder();

        carrierReports(order, CargoTrackingStatus.CargoStatus.IN_TRANSIT, "TK-123");

        assertThat(orderRepository.findById(order.getId()).orElseThrow().getCargoTrackingNo()).isEqualTo("TK-123");
        assertThat(jdbc.queryForList("SELECT tracking_no FROM cargo_shipment_events WHERE order_id = ?",
                String.class, order.getId())).containsExactly("TK-123");
    }

    // ─── İade ────────────────────────────────────────────────────────────────

    @ParameterizedTest(name = "önce teslim edildi: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("İadesi reddedilen siparişin malı bir kez çıkar, kapıda ödemesi bir kez tahsil edilir")
    void rejectingAReturnDeliversTheOrderExactlyOnce(boolean deliveredBefore) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 4);
        Order order = placeSiteOrder(line(fridge, 5));
        PaymentTransaction payment = payAtTheDoor(order);
        moveTo(order, OrderStatus.SHIPPED);
        if (deliveredBefore) changeStatus(order, OrderStatus.DELIVERED);
        Long returnId = requestReturn(order, 5);

        returnService.reject(returnId, "Kullanılmış");

        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(reload(inA).getQuantity() + reload(inB).getQuantity()).isEqualTo(2);
        assertThat(reload(inA).getReservedQuantity() + reload(inB).getReservedQuantity()).isZero();
        assertThat(shares(order)).extracting(OrderStockAllocation::remaining).containsOnly(0);
        assertThat(reload(payment).getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(historyCount(order, "PAYMENT_SUCCESS")).isEqualTo(1);
    }

    @ParameterizedTest(name = "önce teslim edildi: {0}, iade edilen: {1}")
    @CsvSource({"false,3,10", "true,3,10", "false,1,8", "true,1,8"})
    @DisplayName("İade malı teslim alınınca yalnızca müşteride kalan adet stoktan düşmüş olur")
    void receivingAReturnLeavesOnlyTheKeptUnitsDeducted(boolean deliveredBefore, int returned, int expectedQuantity) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        PaymentTransaction payment = payAtTheDoor(order);
        moveTo(order, OrderStatus.SHIPPED);
        if (deliveredBefore) changeStatus(order, OrderStatus.DELIVERED);
        Long returnId = requestReturn(order, returned);
        returnService.approve(returnId, null);

        returnService.markReceived(returnId, null);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.RETURNED);
        assertStock(inA, expectedQuantity, 0);
        assertThat(shares(order)).extracting(OrderStockAllocation::remaining).containsOnly(0);
        assertThat(reload(payment).getStatus()).as("teslim edilmeyen siparişin kapıda ödemesi tahsil edilmiş sayılmaz")
                .isEqualTo(deliveredBefore ? PaymentStatus.SUCCESS : PaymentStatus.INITIATED);
    }

    // ─── Rezervenin serbest kalması ──────────────────────────────────────────

    @Test
    @DisplayName("Panelden iptal bütün payları serbest bırakır")
    void cancellingFromThePanelReleasesEveryShare() {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Stock ovenStock = stock(oven, warehouseB, 10);
        Order order = placeSiteOrder(line(fridge, 5), line(bundle(line(oven, 2)), 2));
        moveTo(order, OrderStatus.PAID);

        changeStatus(order, OrderStatus.CANCELLED);

        assertStock(inA, 3, 0);
        assertStock(inB, 2, 0);
        assertStock(ovenStock, 10, 0);
        assertThat(eventsOf(order, StockEventType.RELEASED)).containsExactlyInAnyOrder(
                tuple(inA.getId(), 3, 0), tuple(inB.getId(), 2, 0), tuple(ovenStock.getId(), 4, 0));
        assertThat(shares(order)).allSatisfy(share ->
                assertThat(share.getReleasedQuantity()).isEqualTo(share.getQuantity()));
    }

    @Test
    @DisplayName("Ödeme zaman aşımı bütün payları serbest bırakır")
    void paymentTimeoutReleasesEveryShare() {
        assertReleasesEveryShare(ClosingPath.PAYMENT_TIMEOUT);
    }

    @Test
    @DisplayName("Havale süresinin dolması bütün payları serbest bırakır")
    void bankTransferExpiryReleasesEveryShare() {
        assertReleasesEveryShare(ClosingPath.TRANSFER_EXPIRY);
    }

    @Test
    @DisplayName("Başarısız ödeme bütün payları serbest bırakır")
    void failedPaymentReleasesEveryShare() {
        assertReleasesEveryShare(ClosingPath.PAYMENT_FAILED);
    }

    @Test
    @DisplayName("Havale reddi bütün payları serbest bırakır")
    void rejectedTransferReleasesEveryShare() {
        assertReleasesEveryShare(ClosingPath.TRANSFER_REJECTED);
    }

    private void assertReleasesEveryShare(ClosingPath path) {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Stock ovenStock = stock(oven, warehouseB, 10);
        Order order = placeSiteOrder(line(fridge, 5), line(bundle(line(oven, 2)), 2));

        close(order, path);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
        assertStock(inA, 3, 0);
        assertStock(inB, 2, 0);
        assertStock(ovenStock, 10, 0);
        assertThat(eventsOf(order, StockEventType.RELEASED)).hasSize(3);
    }

    /** Pay kaydı tutulmadan önce açılmış sipariş hangi yoldan kapanırsa kapansın payları üretilmeli. */
    @ParameterizedTest
    @EnumSource(ClosingPath.class)
    @DisplayName("Eski siparişin payları kapanırken de bulunur")
    void oldOrderReleasesItsSharesOnEveryClosingPath(ClosingPath path) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Stock inB = stock(fridge, warehouseB, 10, 2);
        Order order = oldOrder(OrderStatus.PENDING_PAYMENT, fridge, 5, inA, twoWarehouses(inA, inB));

        close(order, path);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
        assertStock(inA, 10, 0);
        assertStock(inB, 10, 0);
    }

    @Test
    @DisplayName("Elde kalmış bayat sipariş nesnesi kapanmış siparişe pay üretmez")
    void aStaleOrderObjectDoesNotReviveAClosedOrder() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 4);
        Order stale = oldOrder(OrderStatus.PENDING_PAYMENT, fridge, 4, inA, Map.of());
        moveTo(stale, OrderStatus.CANCELLED);

        allocationService.releaseRemaining(stale, "iptal");

        assertThat(shares(stale)).isEmpty();
        assertStock(inA, 10, 4);
    }

    // ─── Ödeme sonrası yeniden ayırma ────────────────────────────────────────

    @Test
    @DisplayName("Süresi dolduktan sonra ödenen sipariş malını tek takım payla yeniden ayırır")
    void reReservingAfterReleaseLeavesOneOpenSetOfShares() {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 4);
        Stock ovenStock = stock(oven, warehouseB, 10);
        Order order = placeSiteOrder(line(fridge, 5), line(bundle(line(oven, 2)), 2));
        PaymentTransaction payment = expiredPayment(order);
        runPaymentTimeoutJob();

        gatewayAnswers(payment, true, order.getGrandTotal());

        assertThat(statusOf(order)).isEqualTo(OrderStatus.PAID);
        assertThat(shares(order).stream().filter(share -> share.getProductId().equals(fridge.getId()))
                .mapToInt(OrderStockAllocation::remaining).sum()).isEqualTo(5);
        assertThat(shares(order).stream().filter(share -> share.getProductId().equals(oven.getId()))
                .mapToInt(OrderStockAllocation::remaining).sum()).isEqualTo(4);
        assertThat(reload(inA).getReservedQuantity() + reload(inB).getReservedQuantity()).isEqualTo(5);
        assertStock(ovenStock, 10, 4);

        changeStatus(order, OrderStatus.CANCELLED);
        assertStock(inA, 3, 0);
        assertStock(inB, 4, 0);
        assertStock(ovenStock, 10, 0);
    }

    @Test
    @DisplayName("Ürünlerden biri yetmiyorsa yeniden ayırma hiçbir şeyi değiştirmez")
    void failedReReservationChangesNothing() {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock fridgeStock = stock(fridge, warehouseA, 5);
        Stock ovenStock = stock(oven, warehouseB, 2);
        Order order = placeSiteOrder(line(fridge, 2), line(oven, 2));
        PaymentTransaction payment = expiredPayment(order);
        runPaymentTimeoutJob();
        jdbc.update("UPDATE stocks SET quantity = 1 WHERE id = ?", ovenStock.getId());

        gatewayAnswers(payment, true, order.getGrandTotal());

        assertStock(fridgeStock, 5, 0);
        assertStock(ovenStock, 1, 0);
        assertThat(shares(order)).extracting(OrderStockAllocation::remaining).containsExactly(0, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    @DisplayName("Aynı ürün hem tek başına hem setin içindeyse toplam ihtiyaca bakılır")
    void reReservationAddsUpTheSameProductAcrossLines() {
        Product fridge = product("Buzdolabı");
        Stock fridgeStock = stock(fridge, warehouseA, 2);
        Order order = placeSiteOrder(line(fridge, 1), line(bundle(line(fridge, 1)), 1));
        PaymentTransaction payment = expiredPayment(order);
        runPaymentTimeoutJob();
        jdbc.update("UPDATE stocks SET quantity = 1 WHERE id = ?", fridgeStock.getId());

        gatewayAnswers(payment, true, order.getGrandTotal());

        assertStock(fridgeStock, 1, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("Pay kaydından önce iptal olmuş sipariş de sonradan ödenince malını ayırır")
    void anOldCancelledOrderReservesAgainWhenPaidLate() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = oldOrder(OrderStatus.CANCELLED, fridge, 4, inA, Map.of());
        PaymentTransaction payment = payment(order, PaymentProvider.IYZICO, PaymentStatus.TIMEOUT);

        gatewayAnswers(payment, true, order.getGrandTotal());

        assertStock(inA, 10, 4);
        assertThat(shares(order)).extracting(OrderStockAllocation::getStockId, OrderStockAllocation::remaining)
                .containsExactly(tuple(inA.getId(), 4));
    }

    @Test
    @DisplayName("Tutarı uyuşmayan geç ödeme iptal edilmiş siparişe mal ayırmaz")
    void aLatePaymentWithTheWrongAmountReservesNothing() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        Order order = placeSiteOrder(line(fridge, 2));
        PaymentTransaction payment = expiredPayment(order);
        runPaymentTimeoutJob();

        gatewayAnswers(payment, true, order.getGrandTotal().subtract(BigDecimal.TEN));

        assertStock(inA, 5, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
    }

    // ─── Aynı siparişe ikinci ödeme cevabı ───────────────────────────────────

    @Test
    @DisplayName("Başarısız ilk deneme, ikinci denemeyle ödenmiş siparişi iptal etmez")
    void aFailedAttemptDoesNotCancelAnOrderPaidByAnother() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        PaymentTransaction first = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        PaymentTransaction second = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        gatewayAnswers(second, true, order.getGrandTotal());

        gatewayAnswers(first, false, null);

        assertThat(statusOf(order)).isEqualTo(OrderStatus.PAID);
        assertStock(inA, 10, 3);
        assertThat(reload(first).getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(reload(second).getStatus()).isEqualTo(PaymentStatus.SUCCESS);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PAID", "PREPARING", "SHIPPED"})
    @DisplayName("Ödenmiş siparişe gelen ikinci tahsilat durumu geri almaz, iade kararı için kayda geçer")
    void aSecondSuccessfulPaymentIsKeptForARefundDecision(OrderStatus reached) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        PaymentTransaction first = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        PaymentTransaction second = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        gatewayAnswers(first, true, order.getGrandTotal());
        moveTo(order, reached);

        gatewayAnswers(second, true, order.getGrandTotal());
        gatewayAnswers(second, true, order.getGrandTotal());

        assertThat(statusOf(order)).isEqualTo(reached);
        assertStock(inA, 10, 3);
        verify(notificationDispatchService, times(1)).notifyOrderConfirmed(any(), eq(order.getOrderNumber()));
        PaymentTransaction extra = reload(second);
        assertThat(extra.getStatus()).isEqualTo(PaymentStatus.REFUND_PENDING);
        assertThat(extra.getPaidAmount()).isEqualByComparingTo(order.getGrandTotal());
        assertThat(extra.getPaidAt()).isNotNull();
        assertThat(paymentRepository.findByOrderIdAndStatus(order.getId(), PaymentStatus.SUCCESS))
                .as("siparişin iadesi asıl ödemeyi bulmaya devam eder")
                .get().extracting(PaymentTransaction::getId).isEqualTo(first.getId());
    }

    @ParameterizedTest(name = "ilk ödeme: {0}")
    @EnumSource(value = PaymentStatus.class, names = {"SUCCESS", "PARTIAL_REFUNDED", "REFUNDED"})
    @DisplayName("Ödendikten sonra iptal edilen sipariş, ikinci tahsilatla yeniden canlanmaz")
    void aSecondPaymentDoesNotReviveAnOrderCancelledAfterBeingPaid(PaymentStatus firstPaymentNow) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        PaymentTransaction first = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        PaymentTransaction second = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        gatewayAnswers(first, true, order.getGrandTotal());
        changeStatus(order, OrderStatus.CANCELLED);
        jdbc.update("UPDATE payment_transactions SET status = ? WHERE id = ?", firstPaymentNow.name(), first.getId());

        gatewayAnswers(second, true, order.getGrandTotal());

        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
        assertStock(inA, 10, 0);
        verify(notificationDispatchService, times(1)).notifyOrderConfirmed(any(), eq(order.getOrderNumber()));
        assertThat(historyCount(order, "PAID")).isEqualTo(1);
        PaymentTransaction extra = reload(second);
        assertThat(extra.getStatus()).isEqualTo(PaymentStatus.REFUND_PENDING);
        assertThat(extra.getPaidAmount()).isEqualByComparingTo(order.getGrandTotal());
        assertThat(extra.getPaidAt()).isNotNull();
        assertThat(reload(first).getStatus())
                .as("ilk ödemenin kaydı değişmez; iadesi tek başarılı ödemeyi bulur")
                .isEqualTo(firstPaymentNow);
    }

    @Test
    @DisplayName("Aynı ödemenin iki eşzamanlı başarı cevabı siparişi bir kez öder")
    void simultaneousAnswersForOnePaymentPayTheOrderOnce() {
        Order order = placeShippedOrder();
        moveTo(order, OrderStatus.PENDING_PAYMENT);
        PaymentTransaction payment = payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
        PaymentCallbackResult paid = gatewayResult(payment, true, order.getGrandTotal());
        Map<String, String> params = Map.of("token", payment.getToken());
        PaymentGateway gateway = mock(PaymentGateway.class);
        when(gatewayFactory.getGateway(any())).thenReturn(gateway);
        when(gateway.handleCallback(any()))
                .thenAnswer(call -> {
                    inAnotherTransaction(() -> paymentService.handlePaymentCallback(params));
                    return paid;
                })
                .thenReturn(paid);

        paymentService.handlePaymentCallback(params);

        verify(notificationDispatchService, times(1)).notifyOrderConfirmed(any(), eq(order.getOrderNumber()));
        assertThat(historyCount(order, "PAID")).isEqualTo(1);
        assertThat(reload(payment).getStatus()).isEqualTo(PaymentStatus.SUCCESS);
    }

    @Test
    @DisplayName("Başlatılamayan ödeme, o sırada ödenmiş siparişi iptal etmez")
    void aFailedPaymentStartDoesNotCancelAnOrderPaidMeanwhile() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        PaymentGateway gateway = mock(PaymentGateway.class);
        when(gatewayFactory.getGateway(any())).thenReturn(gateway);
        when(gateway.initializePayment(any())).thenAnswer(call -> {
            inAnotherTransaction(() -> moveTo(order, OrderStatus.PAID));
            return PaymentInitResult.builder().success(false).errorMessage("Banka yanıt vermedi").build();
        });

        paymentService.initializePayment(order.getId(), "BANK_TRANSFER", 1, "127.0.0.1",
                "basla-" + System.nanoTime(), PaymentCaller.of(customer.getId(), null));

        assertThat(statusOf(order)).isEqualTo(OrderStatus.PAID);
        assertStock(inA, 10, 3);
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    enum ClosingPath { PANEL, PAYMENT_TIMEOUT, PAYMENT_FAILED, TRANSFER_EXPIRY, TRANSFER_REJECTED }

    private void close(Order order, ClosingPath path) {
        switch (path) {
            case PANEL -> changeStatus(order, OrderStatus.CANCELLED);
            case PAYMENT_TIMEOUT -> {
                expiredPayment(order);
                runPaymentTimeoutJob();
            }
            case PAYMENT_FAILED -> gatewayAnswers(
                    payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING), false, null);
            case TRANSFER_EXPIRY -> {
                awaitTransfer(order);
                // Zamanlayıcı kilidinin tablosu testte yok; iş kilitsiz, ara katmansız çağrılır.
                AopTestUtils.<BankTransferExpiryJob>getTargetObject(bankTransferExpiryJob)
                        .cleanupExpiredBankTransfers();
            }
            case TRANSFER_REJECTED -> {
                awaitTransfer(order);
                paymentService.rejectBankTransfer(order.getId(), "Ödeme gelmedi", "admin");
            }
        }
    }

    private void runPaymentTimeoutJob() {
        AopTestUtils.<PaymentTimeoutJob>getTargetObject(paymentTimeoutJob).cleanupExpiredPayments();
    }

    private void awaitTransfer(Order order) {
        Order current = orderRepository.findById(order.getId()).orElseThrow();
        current.setPaymentMethod("BANK_TRANSFER");
        current.setBankTransferDeadline(LocalDateTime.now().minusHours(1));
        orderRepository.save(current);
        payment(order, PaymentProvider.BANK_TRANSFER, PaymentStatus.INITIATED);
    }

    private void changeStatus(Order order, OrderStatus status) {
        OrderStatusUpdateRequest request = new OrderStatusUpdateRequest();
        request.setStatus(status);
        adminOrders.updateStatus(order.getId(), request);
    }

    private Order placeShippedOrder() {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, 10);
        Order order = placeSiteOrder(line(fridge, 3));
        moveTo(order, OrderStatus.SHIPPED);
        return order;
    }

    private Long requestReturn(Order order, int quantity) {
        Long itemId = orderItemRepository.findByOrderId(order.getId()).get(0).getId();
        return returnService.createReturn(customer.getId(), order.getOrderNumber(), ReturnReason.CHANGED_MIND, null,
                List.of(new ReturnRequestService.ReturnItemRequest(itemId, quantity, null))).getId();
    }

    private PaymentTransaction payAtTheDoor(Order order) {
        jdbc.update("UPDATE orders SET payment_method = 'DOOR_CASH' WHERE id = ?", order.getId());
        return payment(order, PaymentProvider.DOOR_PAYMENT, PaymentStatus.INITIATED);
    }

    /** Siparişin okunması ile kilitlenmesi arasındaki tek aralık: kargo geçmişinin yazıldığı an. */
    private void whileTheCarrierNoticeIsRecorded(Runnable change) {
        doAnswer(call -> {
            inAnotherTransaction(change);
            return call.callRealMethod();
        }).when(cargoEventLedger).record(any(), any(), any(), anyBoolean());
    }

    private void inAnotherTransaction(Runnable work) {
        TransactionTemplate separate = new TransactionTemplate(transactionManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        separate.executeWithoutResult(status -> work.run());
    }

    private void carrierReports(Order order, CargoTrackingStatus.CargoStatus status, String trackingNumber) {
        cargoApiService.applyTrackingUpdate(order.getId(), CargoTrackingStatus.builder()
                .status(status).statusText("webservice_shipment_started").trackingNumber(trackingNumber).build(),
                CargoApiService.SOURCE_WEBHOOK);
    }

    private void carrierDelivers(Order order) {
        cargoApiService.applyTrackingUpdate(order.getId(), CargoTrackingStatus.builder()
                .status(CargoTrackingStatus.CargoStatus.DELIVERED).statusText("webservice_shipment_delivered")
                .deliveredAt(LocalDateTime.now()).build(), CargoApiService.SOURCE_WEBHOOK);
    }

    private void gatewayAnswers(PaymentTransaction payment, boolean success, BigDecimal paidAmount) {
        PaymentGateway gateway = mock(PaymentGateway.class);
        when(gatewayFactory.getGateway(any())).thenReturn(gateway);
        when(gateway.handleCallback(any())).thenReturn(gatewayResult(payment, success, paidAmount));
        paymentService.handlePaymentCallback(Map.of("token", payment.getToken()));
    }

    private static PaymentCallbackResult gatewayResult(PaymentTransaction payment, boolean success,
                                                       BigDecimal paidAmount) {
        return PaymentCallbackResult.builder()
                .success(success).token(payment.getToken()).paidPrice(paidAmount).installmentCount(1).build();
    }

    private PaymentTransaction expiredPayment(Order order) {
        return payment(order, PaymentProvider.IYZICO, PaymentStatus.PROCESSING);
    }

    private PaymentTransaction payment(Order order, PaymentProvider provider, PaymentStatus status) {
        PaymentTransaction payment = new PaymentTransaction();
        payment.setOrder(order);
        payment.setIdempotencyKey("pay-" + System.nanoTime());
        payment.setPaymentProvider(provider);
        payment.setStatus(status);
        payment.setAmount(order.getGrandTotal());
        payment.setToken("token-" + System.nanoTime());
        payment.setExpiresAt(LocalDateTime.now().minusMinutes(5));
        return paymentRepository.save(payment);
    }

    /** Geçişin kendisi testin konusu değilken siparişi doğrudan o duruma koyar. */
    private void moveTo(Order order, OrderStatus status) {
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", status.name(), order.getId());
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    private void assertStock(Stock stock, int quantity, int reserved) {
        assertThat(reload(stock)).as("stok satırı %s: adet, rezerve", stock.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private Stock reload(Stock stock) {
        return stockRepository.findById(stock.getId()).orElseThrow();
    }

    private PaymentTransaction reload(PaymentTransaction payment) {
        return paymentRepository.findById(payment.getId()).orElseThrow();
    }

    private int timesDelivered(Order order) {
        return historyCount(order, "DELIVERED");
    }

    private int historyCount(Order order, String newStatus) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM order_status_history WHERE order_id = ? AND new_status = ?",
                Integer.class, order.getId(), newStatus);
    }

    private OrderStatus statusOf(Order order) {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }

    private List<OrderStockAllocation> shares(Order order) {
        return allocationRepository.findByOrderId(order.getId());
    }

    private List<org.assertj.core.groups.Tuple> eventsOf(Order order, StockEventType type) {
        return jdbc.query("SELECT stock_id, old_value, new_value FROM stock_events "
                        + "WHERE order_number = ? AND event_type = ?",
                (row, index) -> tuple(row.getLong(1), row.getInt(2), row.getInt(3)),
                order.getOrderNumber(), type.name());
    }

    // ─── Kurulum ─────────────────────────────────────────────────────────────

    private record Line(Product product, int quantity) {}

    private static Line line(Product product, int quantity) {
        return new Line(product, quantity);
    }

    private static Map<String, Object> twoWarehouses(Stock inA, Stock inB) {
        return Map.of(OrderAllocationService.SNAPSHOT_ALLOCATIONS, List.of(
                Map.of("stockId", inA.getId(), "warehouseId", inA.getWarehouse().getId(), "quantity", 3),
                Map.of("stockId", inB.getId(), "warehouseId", inB.getWarehouse().getId(), "quantity", 2)));
    }

    private Order placeSiteOrder(Line... lines) {
        Cart cart = new Cart();
        cart.setCustomer(customer);
        cart = cartRepository.save(cart);
        for (Line line : lines) {
            CartItem item = new CartItem();
            item.setCart(cart);
            item.setProduct(line.product());
            item.setQuantity(line.quantity());
            cartItemRepository.save(item);
        }
        CustomerAddress address = new CustomerAddress();
        address.setCustomer(customer);
        address.setTitle("Ev");
        address.setAddressType(AddressType.SHIPPING);
        address.setFirstName("Ayşe");
        address.setLastName("Yılmaz");
        address.setPhone("+905001234567");
        address.setCity("Niğde");
        address.setDistrict("Merkez");
        address.setAddressLine("Kale Mah.");
        address = addressRepository.save(address);

        PlaceOrderRequest request = new PlaceOrderRequest();
        request.setShippingAddressId(address.getId());
        request.setPaymentMethod("CREDIT_CARD");
        request.setDistanceSalesContractAccepted(true);
        request.setPreliminaryInfoAccepted(true);
        Long orderId = checkoutService.placeOrder(customer.getId(), request, "127.0.0.1", "test").getOrderId();
        return orderRepository.findById(orderId).orElseThrow();
    }

    /** Pay kaydı tutulmadan önce açılmış sipariş: yalnızca kalem ve snapshot var. */
    private Order oldOrder(OrderStatus status, Product product, int quantity, Stock stock,
                           Map<String, Object> snapshot) {
        BigDecimal total = product.getPrice().multiply(BigDecimal.valueOf(quantity));
        Order order = new Order();
        order.setOrderNumber("ORDESKI" + System.nanoTime() % 1_000_000_000);
        order.setCustomer(customer);
        order.setStatus(status);
        order.setSubtotal(total);
        order.setShippingCost(BigDecimal.ZERO);
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setVatTotal(BigDecimal.ZERO);
        order.setSctTotal(BigDecimal.ZERO);
        order.setGrandTotal(total);
        order.setPaymentMethod("CREDIT_CARD");
        order.setInstallmentCount(1);
        order.setDistanceSalesContractAccepted(true);
        order.setShippingAddressSnapshot(Map.of("city", "Niğde"));
        order.setBillingAddressSnapshot(Map.of("city", "Niğde"));
        order.setIpAddress("127.0.0.1");
        order = orderRepository.save(order);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setUnitPrice(product.getPrice());
        item.setVatRate(BigDecimal.ZERO);
        item.setLineTotal(total);
        item.setProductSnapshot(snapshot);
        if (stock != null) {
            item.setStockId(stock.getId());
            item.setWarehouseId(stock.getWarehouse().getId());
        }
        orderItemRepository.save(item);
        return orderRepository.findById(order.getId()).orElseThrow();
    }

    private Product product(String name) {
        return productRepository.save(newProduct(name));
    }

    private Product newProduct(String name) {
        Product product = new Product();
        product.setName(name);
        product.setSku("DNG-" + System.nanoTime());
        product.setSlug("dongu-" + System.nanoTime());
        product.setCategory(category);
        product.setPrice(new BigDecimal("1000.00"));
        product.setVatRate(new BigDecimal("20.00"));
        product.setActive(true);
        product.setEcommerceVisible(true);
        return product;
    }

    private Product bundle(Line... members) {
        Product set = newProduct("Beyaz Eşya Seti");
        set.setProductType(ProductType.BUNDLE);
        List<BundleItem> items = new ArrayList<>();
        for (Line member : members) {
            BundleItem item = new BundleItem();
            item.setBundle(set);
            item.setProduct(member.product());
            item.setQuantity(member.quantity());
            items.add(item);
        }
        set.setBundleItems(items);
        return productRepository.save(set);
    }

    private Warehouse warehouse(String name) {
        Warehouse warehouse = new Warehouse();
        warehouse.setName(name + " " + System.nanoTime());
        warehouse.setLocation("Niğde");
        return warehouseRepository.save(warehouse);
    }

    private Stock stock(Product product, Warehouse warehouse, int quantity) {
        return stock(product, warehouse, quantity, 0);
    }

    private Stock stock(Product product, Warehouse warehouse, int quantity, int reserved) {
        Stock stock = new Stock();
        stock.setProduct(product);
        stock.setWarehouse(warehouse);
        stock.setQuantity(quantity);
        stock.setReservedQuantity(reserved);
        return stockRepository.save(stock);
    }

    private Customer customer() {
        Customer created = new Customer();
        created.setEmail("dongu" + System.nanoTime() + "@test.com");
        created.setPasswordHash("$2a$10$hashedpassword");
        created.setFirstName("Ayşe");
        created.setLastName("Yılmaz");
        created.setPhone("+905001234567");
        created.setActive(true);
        created.setEmailVerified(true);
        created.setKvkkConsent(true);
        created.setKvkkConsentAt(LocalDateTime.now());
        created.setStatus(CustomerStatus.ACTIVE);
        created.setFailedLoginCount(0);
        return customerRepository.save(created);
    }
}
