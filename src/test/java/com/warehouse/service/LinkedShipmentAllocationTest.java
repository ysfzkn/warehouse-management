package com.warehouse.service;

import com.warehouse.controller.AdminOrderController;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.dto.admin.OrderStatusUpdateRequest;
import com.warehouse.entity.Category;
import com.warehouse.entity.Customer;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.CustomerStatus;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferReturnOrderOutcome;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferType;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.CategoryRepository;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.repository.OrderItemRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.StockTransferRepository;
import com.warehouse.repository.WarehouseRepository;
import com.warehouse.service.OrderAllocationService.AllocationLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Siparişe bağlı sevkiyat, siparişin ayırdığı malı bir kez ve doğru depodan kapatmalı.
 *
 * <p>Sevkiyat siparişin rezervesini kalemin tek stok satırından tahmin ediyordu: başka depodan
 * çıkan malın eski rezervesi sahipsiz kalıyor, aynı adedi iki sevkiyat birden sahiplenebiliyor,
 * sonradan teslim edilen sipariş stoğu ikinci kez düşürebiliyordu.</p>
 *
 * <p>Sınıf bilerek {@code @Transactional} değil: her adım üretimdeki gibi kendi işleminde koşar.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class LinkedShipmentAllocationTest {

    @Autowired private StockTransferService transferService;
    @Autowired private OrderAllocationService allocationService;
    @Autowired private AdminOrderController adminOrders;
    @Autowired private OrderStockAllocationRepository allocationRepository;
    @Autowired private StockRepository stockRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private StockTransferRepository transferRepository;
    @Autowired private JdbcTemplate jdbc;

    @MockBean private AdminSecurityService adminSecurityService;
    @MockBean private NotificationService notificationService;

    private Category category;
    private Warehouse warehouseA;
    private Warehouse warehouseB;
    private Customer customer;

    @BeforeEach
    void setUp() {
        loginAsAdmin();
        category = new Category();
        category.setName("Bağlı Sevkiyat");
        category.setSlug("bagli-sevkiyat-" + System.nanoTime());
        category = categoryRepository.save(category);
        warehouseA = warehouse("Depo A");
        warehouseB = warehouse("Depo B");
        customer = customerRepository.save(newCustomer());
    }

    @AfterEach
    void removeCommittedRows() {
        SecurityContextHolder.clearContext();
        String warehouses = "(" + warehouseA.getId() + "," + warehouseB.getId() + ")";
        String transfers = "(SELECT id FROM stock_transfers WHERE source_warehouse_id IN " + warehouses + ")";
        String returns = "(SELECT id FROM transfer_returns WHERE stock_transfer_id IN " + transfers + ")";
        String orders = "(SELECT id FROM orders WHERE customer_id = " + customer.getId() + ")";
        String products = "(SELECT id FROM products WHERE category_id = " + category.getId() + ")";
        List.of("DELETE FROM transfer_return_items WHERE transfer_return_id IN " + returns,
                "DELETE FROM transfer_returns WHERE stock_transfer_id IN " + transfers,
                "DELETE FROM stock_transfer_items WHERE stock_transfer_id IN " + transfers,
                "DELETE FROM stock_transfers WHERE source_warehouse_id IN " + warehouses,
                "DELETE FROM stock_events WHERE product_id IN " + products,
                "DELETE FROM order_status_history WHERE order_id IN " + orders,
                "DELETE FROM order_items WHERE order_id IN " + orders,
                "DELETE FROM orders WHERE customer_id = " + customer.getId(),
                "DELETE FROM customers WHERE id = " + customer.getId(),
                "DELETE FROM stocks WHERE product_id IN " + products,
                "DELETE FROM products WHERE category_id = " + category.getId(),
                "DELETE FROM warehouses WHERE id IN " + warehouses,
                "DELETE FROM categories WHERE id = " + category.getId()).forEach(jdbc::execute);
    }

    // ─── Payın kapanması ─────────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @EnumSource(Route.class)
    @DisplayName("Ayrılan satırdan çıkan mal siparişin payını kapatır")
    void shipmentFromTheReservedRowClosesTheClaim(Route route) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 1);
        Order order = order(share(fridge, inA, 1));

        StockTransfer shipped = ship(route, order, warehouseA, line(fridge, 1));

        assertStock(inA, 4, 0);
        assertThat(openUnits(order)).isZero();
        assertThat(orderQuantities(shipped)).containsExactly(1);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Route.class)
    @DisplayName("Başka depodan çıkan mal, siparişin ilk deposundaki rezervesini serbest bırakır")
    void shipmentFromAnotherWarehouseFreesTheOriginalReservation(Route route) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 1, 1);
        Stock inB = stock(fridge, warehouseB, 1, 0);
        Order order = order(share(fridge, inA, 1));

        ship(route, order, warehouseB, line(fridge, 1));

        assertStock(inA, 1, 0);
        assertStock(inB, 0, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Başka depodaki pay, bu depoda olmayan malı varmış gibi göstermez")
    void aClaimElsewhereDoesNotMakeUpForMissingStockHere() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 1, 1);
        Stock inB = stock(fridge, warehouseB, 1, 1);
        Order order = order(share(fridge, inA, 1));

        assertThatThrownBy(() -> create(order, warehouseB, line(fridge, 1)))
                .isInstanceOf(WarehouseManagementException.class);

        assertStock(inB, 1, 1);
        assertStock(inA, 1, 1);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Route.class)
    @DisplayName("Kısmi çıkışta siparişin kalanı ayrılmış durur")
    void partialShipmentLeavesTheRestReserved(Route route) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));

        ship(route, order, warehouseA, line(fridge, 1));

        assertStock(inA, 9, 2);
        assertThat(openUnits(order)).isEqualTo(2);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Route.class)
    @DisplayName("Paydan fazlası serbest stoktan düşer")
    void extraUnitsAreTakenAsOrdinaryStock(Route route) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 1);
        Order order = order(share(fridge, inA, 1));

        StockTransfer shipped = ship(route, order, warehouseA, line(fridge, 3));

        assertStock(inA, 7, 0);
        assertThat(orderQuantities(shipped)).containsExactly(1);
    }

    @Test
    @DisplayName("İki planlı çıkış aynı payı sahiplenemez")
    void twoPlannedShipmentsCannotClaimTheSameUnits() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));

        StockTransfer first = plan(order, warehouseA, line(fridge, 2));
        StockTransfer second = plan(order, warehouseA, line(fridge, 2));

        assertThat(orderQuantities(first)).containsExactly(2);
        assertThat(orderQuantities(second)).containsExactly(1);
        assertStock(inA, 10, 4);

        complete(first);
        complete(second);
        assertStock(inA, 6, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Aynı ürün iki satırda yazılırsa pay iki kez sayılmaz")
    void twoLinesOfOneProductShareTheClaim() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));

        StockTransfer planned = plan(order, warehouseA, line(fridge, 2), line(fridge, 2));
        assertThat(orderQuantities(planned)).containsExactly(2, 1);
        assertStock(inA, 10, 4);

        complete(planned);
        assertStock(inA, 6, 0);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Route.class)
    @DisplayName("Setin üyesi kendi payını kapatır, öbür üye ayrılmış kalır")
    void aBundleMemberClosesItsOwnShare(Route route) {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock fridges = stock(fridge, warehouseA, 5, 1);
        Stock ovens = stock(oven, warehouseB, 5, 2);
        Order order = order(new Line(product("Beyaz Eşya Seti"), 1,
                List.of(allocation(fridge, fridges, 1), allocation(oven, ovens, 2))));

        StockTransfer shipped = ship(route, order, warehouseA, line(fridge, 1));

        assertStock(fridges, 4, 0);
        assertStock(ovens, 5, 2);
        keepOrder(shipped, 1);
        assertStock(fridges, 5, 1);
        assertThat(openUnits(order)).isEqualTo(3);
    }

    @Test
    @DisplayName("Başka depodan yola çıkan mal orada ayrılır; iptalde sipariş malsız kalmaz")
    void goodsPlannedFromAnotherWarehouseAreHeldThere() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 1, 1);
        Stock inB = stock(fridge, warehouseB, 1, 0);
        Order order = order(share(fridge, inA, 1));

        StockTransfer planned = plan(order, warehouseB, line(fridge, 1));
        assertStock(inA, 1, 0);
        assertStock(inB, 1, 1);

        cancel(planned);
        assertStock(inB, 1, 1);
        assertThat(openUnits(order)).isEqualTo(1);

        changeStatus(order, OrderStatus.CANCELLED);
        assertStock(inA, 1, 0);
        assertStock(inB, 1, 0);
    }

    // ─── Sipariş başka yoldan kapanırsa ──────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @EnumSource(Route.class)
    @DisplayName("Tamamı çıkmış siparişin sonradan teslimi stoğu yeniden düşürmez")
    void deliveringTheOrderAfterAFullShipmentDoesNotDeductAgain(Route route) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 1);
        Order order = order(share(fridge, inA, 1));
        ship(route, order, warehouseA, line(fridge, 1));
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());

        changeStatus(order, OrderStatus.DELIVERED);

        assertStock(inA, 4, 0);
    }

    @Test
    @DisplayName("Plan açıkken panelden teslim edilen sipariş, plan kapanınca ikinci kez düşmez")
    void anOrderDeliveredWhileThePlanWasOpenIsNotDeductedAgain() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 2);
        Order order = order(share(fridge, inA, 2));
        StockTransfer planned = plan(order, warehouseA, line(fridge, 1), line(fridge, 2));
        assertStock(inA, 5, 3);
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());

        changeStatus(order, OrderStatus.DELIVERED);
        assertStock(inA, 3, 1);
        complete(planned);

        assertStock(inA, 2, 0);
        assertThat(orderQuantities(planned)).containsExactly(1, 1);
    }

    @ParameterizedTest(name = "iptal: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Siparişi iptal edilen planlı çıkış kapanabilir ve iptal edilebilir")
    void aShipmentOutlivesItsCancelledOrder(boolean cancelShipment) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 2);
        Order order = order(share(fridge, inA, 2));
        StockTransfer planned = plan(order, warehouseA, line(fridge, 3));
        changeStatus(order, OrderStatus.CANCELLED);
        assertStock(inA, 10, 1);

        if (cancelShipment) cancel(planned); else complete(planned);

        assertStock(inA, cancelShipment ? 10 : 7, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("İptal edilmiş siparişin geri dönen malı yeniden ayrılmaz")
    void goodsReturningToACancelledOrderComeBackFree() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 2);
        Order order = order(share(fridge, inA, 2));
        StockTransfer shipped = ship(Route.STARTED, order, warehouseA, line(fridge, 2));
        jdbc.update("UPDATE orders SET status = 'CANCELLED' WHERE id = ?", order.getId());

        keepOrder(shipped, 2);

        assertStock(inA, 10, 0);
        assertThat(openUnits(order)).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Ending.class)
    @DisplayName("Siparişi silinmiş sevkiyat hatasız kapanır")
    void aShipmentOutlivesItsDeletedOrder(Ending ending) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 2);
        Order order = order(share(fridge, inA, 2));
        StockTransfer planned = plan(order, warehouseA, line(fridge, 3));
        // Silinen siparişin rezervesi ondan önce çözülmüş olur; üretimde bağ da boşalır.
        allocationService.releaseRemaining(order, "silindi");
        jdbc.update("DELETE FROM order_status_history WHERE order_id = ?", order.getId());
        jdbc.update("DELETE FROM order_items WHERE order_id = ?", order.getId());
        jdbc.update("UPDATE stock_transfers SET order_id = NULL WHERE order_id = ?", order.getId());
        jdbc.update("DELETE FROM orders WHERE id = ?", order.getId());

        end(planned, ending, 3);

        assertStock(inA, ending == Ending.COMPLETE ? 7 : 10, 0);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Ending.class)
    @DisplayName("Stok satırı silinmiş sevkiyat hatasız kapanır, siparişin payı işlenir")
    void aShipmentOutlivesItsStockRow(Ending ending) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 2);
        Order order = order(share(fridge, inA, 2));
        StockTransfer planned = plan(order, warehouseA, line(fridge, 2));
        if (ending == Ending.COMPLETE_AND_RETURN) complete(planned);
        // Yabancı anahtar üretimde kalemin satır numarasını boşaltır.
        jdbc.update("UPDATE stock_transfer_items SET stock_id = NULL WHERE stock_id = ?", inA.getId());
        jdbc.update("DELETE FROM stocks WHERE id = ?", inA.getId());

        if (ending == Ending.COMPLETE_AND_RETURN) keepOrder(planned, 2); else end(planned, ending, 2);

        if (ending == Ending.COMPLETE_AND_RETURN) {
            assertThat(jdbc.queryForMap("SELECT quantity, reserved_quantity FROM stocks WHERE product_id = ?",
                    fridge.getId()).values()).as("mal rafa döndü, satırı yeniden açıldı")
                    .containsExactly(2, 2);
        }
        assertThat(openUnits(order)).isEqualTo(ending == Ending.COMPLETE ? 0 : 2);
    }

    // ─── İade, silme, düzeltme ───────────────────────────────────────────────

    @Test
    @DisplayName("Silinen ya da siparişi açık bırakan iade payı geri kurar")
    void deletingOrKeepingOrderAfterReturnRestoresTheClaim() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 2);
        Order order = order(share(fridge, inA, 2));
        StockTransfer returned = ship(Route.STARTED, order, warehouseA, line(fridge, 3));

        keepOrder(returned, 1);
        assertStock(inA, 8, 1);
        keepOrder(returned, 2);
        assertStock(inA, 10, 2);
        assertThat(openUnits(order)).isEqualTo(2);

        StockTransfer resent = ship(Route.STARTED, order, warehouseA, line(fridge, 2));
        assertStock(inA, 8, 0);
        delete(resent);
        assertStock(inA, 10, 2);
        assertThat(openUnits(order)).isEqualTo(2);
    }

    @Test
    @DisplayName("Başka depodan çıkıp dönen mal, döndüğü depoda ayrılır")
    void returnedGoodsAreReservedWhereTheyCameBack() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 2);
        Stock inB = stock(fridge, warehouseB, 5, 0);
        Order order = order(share(fridge, inA, 2));

        keepOrder(ship(Route.DIRECT, order, warehouseB, line(fridge, 2)), 2);

        assertStock(inA, 5, 0);
        assertStock(inB, 5, 2);
        assertThat(shares(order)).filteredOn(share -> share.remaining() > 0)
                .extracting(OrderStockAllocation::getStockId, OrderStockAllocation::remaining)
                .containsExactly(tuple(inB.getId(), 2));
    }

    @Test
    @DisplayName("Bağlı makbuz azaltılınca payın o kısmı yeniden açılır")
    void reducingALinkedReceiptReopensThatPartOfTheClaim() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));
        StockTransfer receipt = handOver(order, warehouseA, line(fridge, 3));
        OrderStatus before = statusOf(order);

        edit(receipt, warehouseA, line(fridge, 2));

        assertStock(inA, 8, 1);
        assertThat(openUnits(order)).isEqualTo(1);
        assertThat(orderQuantities(receipt)).containsExactly(2);
        assertThat(statusOf(order)).isEqualTo(before);
    }

    @Test
    @DisplayName("Artırılan makbuz önce siparişin kalan payını kullanır")
    void increasingALinkedReceiptUsesTheRemainingClaim() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 4, 3);
        Order order = order(share(fridge, inA, 3));
        StockTransfer receipt = handOver(order, warehouseA, line(fridge, 1));
        assertStock(inA, 3, 2);

        edit(receipt, warehouseA, line(fridge, 4));

        assertStock(inA, 0, 0);
        assertThat(orderQuantities(receipt)).containsExactly(3);
    }

    @Test
    @DisplayName("Makbuzun deposu düzeltilince pay yine bir kez kapanır")
    void movingALinkedReceiptToAnotherWarehouseKeepsTheClaimClosed() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 2);
        Stock inB = stock(fridge, warehouseB, 5, 0);
        Order order = order(share(fridge, inA, 2));
        StockTransfer receipt = handOver(order, warehouseA, line(fridge, 2));

        edit(receipt, warehouseB, line(fridge, 2));

        assertStock(inA, 5, 0);
        assertStock(inB, 3, 0);
        assertThat(openUnits(order)).isZero();
        assertThat(orderQuantities(receipt)).containsExactly(2);
    }

    @ParameterizedTest(name = "silinen sevkiyat: {0}")
    @ValueSource(ints = {0, 1})
    @DisplayName("Tamamlanmış iki mükerrerden biri silinince tek çıkış kalır, rezerve kalmaz")
    void deletingOneOfTwoCompletedDuplicatesLeavesOneExit(int deleted) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));
        List<StockTransfer> both = List.of(ship(Route.STARTED, order, warehouseA, line(fridge, 3)),
                ship(Route.STARTED, order, warehouseA, line(fridge, 3)));
        assertStock(inA, 4, 0);

        delete(both.get(deleted));

        assertStock(inA, 7, 0);
        assertThat(openUnits(order)).isZero();
        assertThat(orderQuantities(both.get(1 - deleted))).containsExactly(3);
    }

    @ParameterizedTest(name = "silerek: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Vazgeçilen sevkiyatın payını yoldaki öbür sevkiyat devralır")
    void theOtherShipmentTakesOverAReleasedClaim(boolean deleting) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));
        StockTransfer first = plan(order, warehouseA, line(fridge, 3));
        StockTransfer second = plan(order, warehouseA, line(fridge, 3));
        assertStock(inA, 10, 6);

        if (deleting) delete(first); else cancel(first);
        assertStock(inA, 10, 3);

        complete(second);
        assertStock(inA, 7, 0);
        assertThat(openUnits(order)).isZero();
    }

    // ─── Bu sürümden önce açılmış sevkiyatlar ────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @EnumSource(Ending.class)
    @DisplayName("Eskiden yola çıkmış sevkiyat, geçişte yazılan payla kapanır")
    void aShipmentAlreadyOnTheRoadEndsCleanly(Ending ending) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = oldOrder(OrderStatus.SHIPPED, fridge, 3, inA);
        // Eski kural: 4 adedin 3'ünü sipariş, 1'ini sevkiyat ayırdı.
        jdbc.update("UPDATE stocks SET reserved_quantity = 4 WHERE id = ?", inA.getId());
        StockTransfer old = oldShipment(order, warehouseA, fridge, inA, 4, 3, TransferStatus.IN_TRANSIT);

        end(old, ending, 4);

        assertStock(inA, ending == Ending.COMPLETE ? 6 : 10, ending == Ending.COMPLETE ? 0 : 3);
    }

    @Test
    @DisplayName("Eskiden tamamlanmış sevkiyatın iadesi siparişin payını kurar")
    void returningAnOldCompletedShipmentReservesTheGoodsAgain() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 7, 0);
        Order order = oldOrder(OrderStatus.DELIVERED, fridge, 3, inA);
        StockTransfer old = oldShipment(order, warehouseA, fridge, inA, 4, 0, TransferStatus.COMPLETED);

        keepOrder(old, 4);

        assertStock(inA, 11, 3);
        assertThat(openUnits(order)).isEqualTo(3);
    }

    @Test
    @DisplayName("Eskiden tamamlanmış mükerrer silinince payı yoldaki sevkiyat kapatır")
    void deletingAnOldCompletedDuplicateLetsTheOtherDeliver() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 7, 0);
        Order order = oldOrder(OrderStatus.DELIVERED, fridge, 3, inA);
        StockTransfer first = oldShipment(order, warehouseA, fridge, inA, 3, 0, TransferStatus.COMPLETED);
        StockTransfer second = oldShipment(order, warehouseA, fridge, inA, 3, 3, TransferStatus.IN_TRANSIT);

        delete(first);
        assertStock(inA, 10, 3);
        complete(second);

        assertStock(inA, 7, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Eskiden iade alınıp yeniden yola çıkarılan malın rezervesi teslimde kapanır")
    void anOldResentShipmentClosesTheReservationLeftByItsReturn() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = oldOrder(OrderStatus.DELIVERED, fridge, 3, inA);
        StockTransfer returned = oldShipment(order, warehouseA, fridge, inA, 3, 0, TransferStatus.COMPLETED);
        jdbc.update("UPDATE stock_transfers SET returned_quantity = 3 WHERE id = ?", returned.getId());
        jdbc.update("UPDATE stock_transfer_items SET returned_quantity = 3 WHERE stock_transfer_id = ?",
                returned.getId());
        StockTransfer resent = oldShipment(order, warehouseA, fridge, inA, 3, 3, TransferStatus.IN_TRANSIT);

        complete(resent);

        assertStock(inA, 7, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Eskiden panelden teslim edilmiş siparişin yoldaki sevkiyatı stoğu yeniden düşürmez")
    void anOldOrderDeliveredFromThePanelIsNotDeductedAgain() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 7, 0);
        Order order = oldOrder(OrderStatus.DELIVERED, fridge, 3, inA);
        StockTransfer old = oldShipment(order, warehouseA, fridge, inA, 3, 3, TransferStatus.IN_TRANSIT);

        complete(old);

        assertStock(inA, 7, 0);
    }

    // ─── Eşzamanlılık ────────────────────────────────────────────────────────

    @Test
    @DisplayName("Aynı teslimat iki yerden aynı anda kapatılırsa stok bir kez düşer")
    void simultaneousCompletionsDeductOnce() throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));
        StockTransfer planned = plan(order, warehouseA, line(fridge, 3));

        together(() -> complete(planned), () -> complete(planned));

        assertStock(inA, 7, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Aynı anda yola çıkan iki sevkiyat aynı payı sahiplenemez")
    void simultaneousStartsDoNotShareAClaim() throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));
        StockTransfer first = create(order, warehouseA, line(fridge, 3));
        StockTransfer second = create(order, warehouseA, line(fridge, 3));

        together(() -> transferService.startTransfer(first.getId()),
                () -> transferService.startTransfer(second.getId()));

        assertStock(inA, 10, 6);
        assertThat(orderQuantities(first).get(0) + orderQuantities(second).get(0)).isEqualTo(3);
    }

    @Test
    @DisplayName("Teslimat kapanırken sipariş panelden teslim edilirse stok bir kez düşer")
    void completionRacingThePanelDeductsOnce() throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(share(fridge, inA, 3));
        StockTransfer planned = plan(order, warehouseA, line(fridge, 3));
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());

        together(() -> complete(planned), () -> {
            try {
                changeStatus(order, OrderStatus.DELIVERED);
            } catch (RuntimeException e) {
                // Sevkiyat önce bittiyse sipariş zaten teslim edilmiştir; ikinci geçiş reddedilir.
                assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
            }
        });

        assertStock(inA, 7, 0);
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    /** Bağlı malın depodan çıkabildiği dört yol. */
    enum Route { STARTED, DIRECT, HANDOVER, PLANNED }

    enum Ending { COMPLETE, CANCEL, DELETE, COMPLETE_AND_RETURN }

    private StockTransfer ship(Route route, Order order, Warehouse from, Line... lines) {
        return switch (route) {
            case STARTED -> {
                StockTransfer created = create(order, from, lines);
                transferService.startTransfer(created.getId());
                yield complete(created);
            }
            case DIRECT -> complete(create(order, from, lines));
            case HANDOVER -> handOver(order, from, lines);
            case PLANNED -> complete(plan(order, from, lines));
        };
    }

    private void end(StockTransfer transfer, Ending ending, int quantity) {
        switch (ending) {
            case COMPLETE -> complete(transfer);
            case CANCEL -> cancel(transfer);
            case DELETE -> delete(transfer);
            case COMPLETE_AND_RETURN -> {
                complete(transfer);
                if (transferService.getTransferByIdOrThrow(transfer.getId()).getOrderId() == null) {
                    giveBack(transfer, quantity, null);
                } else {
                    keepOrder(transfer, quantity);
                }
            }
        }
    }

    private StockTransfer complete(StockTransfer transfer) {
        return transferService.completeTransfer(transfer.getId(), null);
    }

    private void cancel(StockTransfer transfer) {
        transferService.cancelTransfer(transfer.getId(), "vazgeçildi");
    }

    private void delete(StockTransfer transfer) {
        transferService.deleteTransfer(transfer.getId(), "kod");
    }

    private void keepOrder(StockTransfer shipped, int quantity) {
        giveBack(shipped, quantity, TransferReturnOrderOutcome.KEEP_ORDER);
    }

    private void giveBack(StockTransfer shipped, int quantity, TransferReturnOrderOutcome outcome) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT MIN(id) FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, shipped.getId()));
        line.setQuantity(quantity);
        TransferReturnRequest request = new TransferReturnRequest();
        request.setReason(TransferReturnReason.UNDELIVERED);
        request.setOrderOutcome(outcome);
        request.setItems(List.of(line));
        transferService.recordReturn(shipped.getId(), request);
    }

    private StockTransfer create(Order order, Warehouse from, Line... lines) {
        StockTransfer transfer = shipmentOf(order, from);
        for (Line line : lines) {
            StockTransferItem item = new StockTransferItem();
            item.setProduct(line.product());
            item.setQuantity(line.quantity());
            transfer.addItem(item);
        }
        return transferService.createTransfer(transfer);
    }

    private StockTransfer shipmentOf(Order order, Warehouse from) {
        StockTransfer transfer = new StockTransfer();
        transfer.setSourceWarehouse(from);
        transfer.setTransferType(TransferType.CUSTOMER_DELIVERY);
        transfer.setCustomerFullName("Ayşe Yılmaz");
        transfer.setCustomerPhone("05001234567");
        transfer.setCustomerAddress("Kale Mah. Niğde");
        transfer.setDriverName("Ahmet Yılmaz");
        transfer.setDriverTcId("12345678901");
        transfer.setDriverPhone("05551234567");
        transfer.setVehiclePlate("51 ATS 303");
        transfer.setOrderId(order.getId());
        transfer.setTransferDate(LocalDateTime.now());
        return transfer;
    }

    private StockTransfer handOver(Order order, Warehouse from, Line... lines) {
        return transferService.createServiceHandover(handoverRequest(order, from, null, lines));
    }

    private StockTransfer plan(Order order, Warehouse from, Line... lines) {
        return transferService.createServiceHandover(
                handoverRequest(order, from, LocalDateTime.now().plusDays(3), lines));
    }

    private ServiceHandoverRequest handoverRequest(Order order, Warehouse from, LocalDateTime scheduledAt,
                                                   Line... lines) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(from.getId());
        request.setCustomerFullName("Ayşe Yılmaz");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setOrderId(order.getId());
        request.setScheduledDeliveryAt(scheduledAt);
        request.setItems(requestLines(lines));
        return request;
    }

    private void edit(StockTransfer receipt, Warehouse from, Line... lines) {
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(from.getId());
        request.setItems(requestLines(lines));
        request.setReason("yanlış girildi");
        transferService.updateHandoverContents(receipt.getId(), request);
    }

    private static List<ServiceHandoverRequest.Item> requestLines(Line... lines) {
        return Arrays.stream(lines).map(line -> {
            ServiceHandoverRequest.Item item = new ServiceHandoverRequest.Item();
            item.setProductId(line.product().getId());
            item.setQuantity(line.quantity());
            return item;
        }).toList();
    }

    private void changeStatus(Order order, OrderStatus status) {
        OrderStatusUpdateRequest request = new OrderStatusUpdateRequest();
        request.setStatus(status);
        adminOrders.updateStatus(order.getId(), request);
    }

    private void together(Runnable... jobs) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(jobs.length);
        try {
            List<Future<?>> running = new ArrayList<>();
            for (Runnable job : jobs) {
                running.add(pool.submit(() -> {
                    loginAsAdmin();
                    start.await();
                    job.run();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> job : running) job.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    private void assertStock(Stock stock, int quantity, int reserved) {
        assertThat(stockRepository.findById(stock.getId()).orElseThrow())
                .as("stok satırı %s: adet, rezerve", stock.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private List<OrderStockAllocation> shares(Order order) {
        return allocationRepository.findByOrderId(order.getId());
    }

    private int openUnits(Order order) {
        return shares(order).stream().mapToInt(OrderStockAllocation::remaining).sum();
    }

    private List<Integer> orderQuantities(StockTransfer transfer) {
        return jdbc.queryForList("SELECT order_quantity FROM stock_transfer_items WHERE stock_transfer_id = ? "
                + "ORDER BY id", Integer.class, transfer.getId());
    }

    private OrderStatus statusOf(Order order) {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }

    // ─── Kurulum ─────────────────────────────────────────────────────────────

    /** Sevkiyatta ürün ve adet; siparişte ayrıca payların dağılımı. */
    private record Line(Product product, int quantity, List<AllocationLine> shares) {}

    private static Line line(Product product, int quantity) {
        return new Line(product, quantity, List.of());
    }

    private static Line share(Product product, Stock stock, int quantity) {
        return new Line(product, quantity, List.of(allocation(product, stock, quantity)));
    }

    private static AllocationLine allocation(Product product, Stock stock, int quantity) {
        return new AllocationLine(product.getId(), stock.getId(), stock.getWarehouse().getId(), quantity);
    }

    /** Payları kaydedilmiş, ödenmiş sipariş. */
    private Order order(Line... lines) {
        Order order = orderRepository.save(newOrder(OrderStatus.PREPARING));
        for (Line line : lines) {
            AllocationLine first = line.shares().get(0);
            OrderItem item = orderItem(order, line.product(), line.quantity(), first.stockId(), first.warehouseId());
            allocationService.record(item, line.shares());
        }
        return order;
    }

    /** Pay kaydı tutulmadan önce açılmış sipariş. */
    private Order oldOrder(OrderStatus status, Product product, int quantity, Stock stock) {
        Order order = orderRepository.save(newOrder(status));
        orderItem(order, product, quantity, stock.getId(), stock.getWarehouse().getId());
        return order;
    }

    /** Bu sürümden önceki koddan kalan kayıt; doğrudan yazılır, stok hareketi yapmaz. */
    private StockTransfer oldShipment(Order order, Warehouse from, Product product, Stock stock,
                                      int quantity, int orderQuantity, TransferStatus status) {
        StockTransfer created = shipmentOf(order, from);
        created.setQuantity(quantity);
        created.setStatus(status);
        created.setOrderNumber(order.getOrderNumber());
        created.setCreatedBy("admin");
        StockTransferItem item = new StockTransferItem();
        item.setProduct(product);
        item.setStockId(stock.getId());
        item.setQuantity(quantity);
        item.setOrderQuantity(orderQuantity);
        created.addItem(item);
        return transferRepository.save(created);
    }

    private OrderItem orderItem(Order order, Product product, int quantity, Long stockId, Long warehouseId) {
        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setUnitPrice(product.getPrice());
        item.setVatRate(BigDecimal.ZERO);
        item.setLineTotal(product.getPrice().multiply(BigDecimal.valueOf(quantity)));
        item.setProductSnapshot(Map.of("name", product.getName()));
        item.setStockId(stockId);
        item.setWarehouseId(warehouseId);
        return orderItemRepository.save(item);
    }

    private Order newOrder(OrderStatus status) {
        Order order = new Order();
        order.setOrderNumber("ORDBAG" + System.nanoTime() % 1_000_000_000_000L);
        order.setCustomer(customer);
        order.setStatus(status);
        order.setSubtotal(BigDecimal.TEN);
        order.setShippingCost(BigDecimal.ZERO);
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setVatTotal(BigDecimal.ZERO);
        order.setSctTotal(BigDecimal.ZERO);
        order.setGrandTotal(BigDecimal.TEN);
        order.setPaymentMethod("CREDIT_CARD");
        order.setInstallmentCount(1);
        order.setDistanceSalesContractAccepted(true);
        order.setShippingAddressSnapshot(Map.of("city", "Niğde"));
        order.setBillingAddressSnapshot(Map.of("city", "Niğde"));
        order.setIpAddress("127.0.0.1");
        return order;
    }

    private Product product(String name) {
        Product product = new Product();
        product.setName(name);
        product.setSku("BAG-" + System.nanoTime());
        product.setSlug("bagli-" + System.nanoTime());
        product.setCategory(category);
        product.setPrice(new BigDecimal("1000.00"));
        product.setVatRate(new BigDecimal("20.00"));
        product.setActive(true);
        return productRepository.save(product);
    }

    private Warehouse warehouse(String name) {
        Warehouse warehouse = new Warehouse();
        warehouse.setName(name + " " + System.nanoTime());
        warehouse.setLocation("Niğde");
        return warehouseRepository.save(warehouse);
    }

    private Stock stock(Product product, Warehouse warehouse, int quantity, int reserved) {
        Stock stock = new Stock();
        stock.setProduct(product);
        stock.setWarehouse(warehouse);
        stock.setQuantity(quantity);
        stock.setReservedQuantity(reserved);
        return stockRepository.save(stock);
    }

    private static Customer newCustomer() {
        Customer created = new Customer();
        created.setEmail("bagli" + System.nanoTime() + "@test.com");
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
        return created;
    }

    private static void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", "pw", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }
}
