package com.warehouse.service;

import com.warehouse.controller.AdminOrderController;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.dto.admin.OrderStatusUpdateRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.ReturnRequest;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.ReturnReason;
import com.warehouse.enums.ReturnStatus;
import com.warehouse.enums.TransferReturnOrderOutcome;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.service.OrderAllocationService.AllocationLine;
import com.warehouse.service.ReturnRequestService.ReturnItemRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * İade edilen siparişin malı, çıktığı satırlara ve yalnızca bir kez dönmeli; kapanan sipariş mal
 * ayırmayı bırakmalı.
 *
 * <p>Teslim payları kendi satırlarından düşürmeye başlayınca site iadesi geride kaldı: malı hâlâ
 * kalemin tek satırına ekliyordu. İade edilen set stoğa hiç dönmüyor, iki depodan çıkan malın hepsi
 * tek depoya giriyordu. Sevkiyat iadesiyle geri gelmiş mal "Teslim Alındı" ile ikinci kez ekleniyor,
 * panelden iade edildi yapılan sipariş de yeniden ayrılmış malını hiç bırakmıyordu.</p>
 */
class ReturnedOrderStockTest extends OrderReservationFixture {

    @Autowired private ReturnRequestService returnService;
    @Autowired private AdminOrderController adminOrders;

    @MockBean private EmailService emailService;

    @AfterEach
    void removeReturnRequests() {
        String requests = "(SELECT id FROM return_requests WHERE customer_id = " + ayse.getId() + ")";
        jdbc.execute("DELETE FROM return_request_items WHERE return_request_id IN " + requests);
        jdbc.execute("DELETE FROM return_requests WHERE customer_id = " + ayse.getId());
    }

    // ─── Malın döndüğü satır ─────────────────────────────────────────────────

    @ParameterizedTest(name = "2 setten {0} iade")
    @CsvSource({"2,10,10", "1,9,8"})
    @DisplayName("İade edilen setin üyeleri kendi adetleriyle stoğa döner")
    void aReturnedSetPutsItsMembersBack(int returned, int fridgesAfter, int ovensAfter) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 2);
        Stock oven = stock(product("Fırın"), warehouseB, 10, 4);
        Order order = setOrder(2, allocation(fridge, 2), allocation(oven, 4));
        deliverFromPanel(order);

        receive(approvedReturn(order, returned));

        assertStock(fridge, fridgesAfter, 0);
        assertStock(oven, ovensAfter, 0);
    }

    @ParameterizedTest(name = "5 adetten {0} iade")
    @CsvSource({"5,3,2", "4,3,1", "2,2,0"})
    @DisplayName("İki depodan çıkan mal, hiçbir depoya verdiğinden fazla dönmez")
    void eachWarehouseGetsBackNoMoreThanItGave(int returned, int backInA, int backInB) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3, 3);
        Stock inB = stock(fridge, warehouseB, 2, 2);
        Order order = twoWarehouseOrder(inA, 3, inB, 2);
        deliverFromPanel(order);

        receive(approvedReturn(order, returned));

        assertStock(inA, backInA, 0);
        assertStock(inB, backInB, 0);
    }

    @Test
    @DisplayName("Yalnızca set iade edilince mal, aynı ürünün tek satılan kaleminin satırına değil setin satırına döner")
    void aReturnedLineGoesBackToItsOwnRow() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 1, 1);
        Stock inB = stock(fridge, warehouseB, 1, 1);
        Order order = order(ayse, OrderStatus.SHIPPED, share(inA, 1));
        OrderItem set = setLine(order, 1, allocation(inB, 1));
        deliverFromPanel(order);

        receive(approvedReturn(order, set, 1));

        assertStock(inA, 0, 0);
        assertStock(inB, 1, 0);
    }

    @ParameterizedTest(name = "önce planlandı: {0}")
    @CsvSource({"false", "true"})
    @DisplayName("Başka depodan bağlı makbuzla çıkan mal, ayrıldığı depoya değil çıktığı depoya döner")
    void goodsFromALinkedReceiptGoBackToTheRowTheyLeft(boolean planned) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 3);
        Stock inB = stock(fridge, warehouseB, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        if (planned) {
            transferService.completeTransfer(plan(order, warehouseB, fridge, 3).transfer().getId(), null);
        } else {
            handOver(order, null, warehouseB, fridge, 3);
        }
        assertStock(inA, 5, 0);
        assertStock(inB, 2, 0);

        receive(approvedReturn(order, 3));

        assertStock(inA, 5, 0);
        assertStock(inB, 5, 0);
    }

    @Test
    @DisplayName("Bir kısmı makbuzla başka depodan, kalanı panelden çıkan malın her adedi kendi satırına döner")
    void aMixedOrderReturnsEveryUnitToTheRowItLeft() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 3);
        Stock inB = stock(fridge, warehouseB, 5, 0);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        handOver(order, null, warehouseB, fridge, 1);
        deliverFromPanel(order);
        assertStock(inA, 3, 0);
        assertStock(inB, 4, 0);

        receive(approvedReturn(order, 3));

        assertStock(inA, 5, 0);
        assertStock(inB, 5, 0);
    }

    @Test
    @DisplayName("Satırı silinmiş mal, sevkiyat iadesindeki gibi o depoda ürünün satırına döner")
    void goodsOfADeletedRowReturnToTheirWarehouse() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3, 3);
        Stock inB = stock(fridge, warehouseB, 2, 2);
        Order order = twoWarehouseOrder(inA, 3, inB, 2);
        deliverFromPanel(order);
        jdbc.update("UPDATE order_items SET stock_id = NULL WHERE order_id = ?", order.getId());
        jdbc.update("DELETE FROM stocks WHERE id = ?", inA.getId());

        receive(approvedReturn(order, 5));

        assertStock(inB, 2, 0);
        assertThat(quantitiesIn(warehouseA, fridge)).containsExactly(3);
    }

    @Test
    @DisplayName("Satırı silinmiş emanet mal başkasının satırına değil müşterinin adına döner")
    void consignedGoodsReturnUnderTheirOwnersName() {
        jdbc.update("UPDATE warehouses SET warehouse_type = 'EMANET_DEPO' WHERE id = ?", warehouseA.getId());
        Product fridge = product("Buzdolabı");
        Stock own = consigned(fridge, "Ayşe Yılmaz", 3, 3);
        Stock other = consigned(fridge, "Mehmet Kaya", 4, 0);
        Order order = order(ayse, OrderStatus.SHIPPED, share(own, 3));
        deliverFromPanel(order);
        jdbc.update("UPDATE order_items SET stock_id = NULL WHERE order_id = ?", order.getId());
        jdbc.update("DELETE FROM stocks WHERE id = ?", own.getId());

        receive(approvedReturn(order, 3));

        assertStock(other, 4, 0);
        assertThat(jdbc.queryForList("SELECT quantity FROM stocks WHERE product_id = ? AND customer_name = ?",
                Integer.class, fridge.getId(), "Ayşe Yılmaz")).containsExactly(3);
    }

    @Test
    @DisplayName("Pay kaydı olmayan eski siparişin malı kalemin satırına döner")
    void anOldOrderStillReturnsToTheRowOfItsLine() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 7, 0);
        Order order = oldOrder(ayse, OrderStatus.DELIVERED, inA, 3);
        deliveredEarlier(order);

        receive(approvedReturn(order, 2));

        assertStock(inA, 9, 0);
        assertThat(allocationRepository.findByOrderId(order.getId())).isEmpty();
    }

    @Test
    @DisplayName("Pay kaydından önce teslim edilmiş setin iadesi stoğa dokunmaz ama talep kapanabilir")
    void anOldSetWithoutAnyStockRowCanStillBeReceived() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 7, 0);
        Order order = orderRepository.save(newOrder(ayse, OrderStatus.DELIVERED));
        item(order, product("Beyaz Eşya Seti"), 1, null, null, snapshotOf(allocation(fridge, 1)));
        deliveredEarlier(order);

        ReturnRequest received = receive(approvedReturn(order, 1));

        assertThat(received.getStatus()).as("para iadesi ancak bu durumda açılır").isEqualTo(ReturnStatus.RECEIVED);
        assertStock(fridge, 7, 0);
    }

    // ─── Aynı mal iki kez eklenmez ───────────────────────────────────────────

    @Test
    @DisplayName("Sevkiyat iadesiyle dönen mal, iade talebi teslim alınınca yeniden eklenmez")
    void goodsBroughtBackByTheShipmentAreNotAddedAgain() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        Long shipped = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
        Long request = approvedReturn(order, 3);
        bringBack(shipped, 3, TransferReturnOrderOutcome.RETURN_ORDER);
        assertStock(inA, 10, 0);

        ReturnRequest received = receive(request);

        assertStock(inA, 10, 0);
        assertThat(received.getStatus()).as("para iadesi ancak bu durumda açılır").isEqualTo(ReturnStatus.RECEIVED);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.RETURNED);
    }

    @ParameterizedTest(name = "talep {0} adet")
    @CsvSource({"3,5,5", "2,4,5"})
    @DisplayName("Talebin yalnızca sevkiyatla dönmemiş kalanı eklenir ve kendi satırına döner")
    void onlyTheRestOfTheRequestIsAdded(int requested, int inAAfter, int inBAfter) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 1);
        Stock inB = stock(fridge, warehouseB, 5, 2);
        Order order = twoWarehouseOrder(inA, 1, inB, 2);
        Long shipped = handOver(order, null, warehouseB, fridge, 2).transfer().getId();
        deliverFromPanel(order);
        Long request = approvedReturn(order, requested);
        bringBack(shipped, 2, TransferReturnOrderOutcome.RETURN_ORDER);
        assertStock(inB, 5, 0);

        receive(request);

        assertStock(inA, inAAfter, 0);
        assertStock(inB, inBAfter, 0);
    }

    @Test
    @DisplayName("Setin sevkiyatla dönen üyesi yeniden eklenmez, öbür üyesi eklenir")
    void aMemberAlreadyBackIsNotAddedAgain() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 10, 1);
        Stock oven = stock(product("Fırın"), warehouseA, 10, 2);
        Order order = setOrder(1, allocation(fridge, 1), allocation(oven, 2));
        Long shipped = handOver(order, null, warehouseA, oven.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        Long request = approvedReturn(order, 1);
        bringBack(shipped, 2, TransferReturnOrderOutcome.RETURN_ORDER);

        receive(request);

        assertStock(fridge, 10, 0);
        assertStock(oven, 10, 0);
    }

    @ParameterizedTest(name = "talep {0} adet, sonra sevkiyatla {1} adet döndü, sipariş panelden kapatıldı: {3}")
    @CsvSource({"3,3,10,false", "3,1,10,false", "1,3,10,false", "1,2,9,false",
            "3,3,10,true", "3,1,10,true", "1,3,10,true", "1,2,9,true"})
    @DisplayName("Siparişi açık bırakan iadeden sonra da mal bir kez geri gelmiş olur")
    void keepingTheOrderStillNetsOut(int requested, int broughtBack, int after, boolean closedFromThePanel) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        Long shipped = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
        Long request = approvedReturn(order, requested);
        bringBack(shipped, broughtBack, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(inA, 7 + broughtBack, broughtBack);
        if (closedFromThePanel) changeStatus(order, OrderStatus.RETURNED);

        receive(request);

        assertStock(inA, after, 0);
    }

    @ParameterizedTest(name = "önce sevkiyatla {0} adet döndü")
    @CsvSource({"2", "3"})
    @DisplayName("Sevkiyatla dönmüş maldan sonra istenen iade, yalnızca hâlâ dışarıda olanı ekler")
    void aLaterRequestAddsOnlyWhatIsStillOut(int broughtBack) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        Long shipped = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
        bringBack(shipped, broughtBack, TransferReturnOrderOutcome.KEEP_ORDER);

        receive(approvedReturn(order, 1));

        assertStock(inA, 10, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Kapıda reddedilip depoya dönen ürün, siparişin başka ürünü iade edilince stoktan düşmez")
    void returningOneLineLeavesTheGoodsOfAnotherOnTheShelf() {
        Product hob = product("Ocak");
        Product fridge = product("Buzdolabı");
        Stock hobs = stock(hob, warehouseA, 10, 1);
        Stock fridges = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(hobs, 1), share(fridges, 3));
        handOver(order, null, warehouseA, hob, 1);
        Long refused = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
        bringBack(refused, 3, TransferReturnOrderOutcome.KEEP_ORDER);

        receive(approvedReturn(order, 1));

        assertStock(hobs, 10, 0);
        assertStock(fridges, 10, 0);
    }

    @Test
    @DisplayName("Depoya dönen mal kargoyla yeniden gönderildiyse dışarıda sayılır")
    void goodsSentAgainByCargoAreStillOut() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        Long shipped = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
        bringBack(shipped, 3, TransferReturnOrderOutcome.KEEP_ORDER);
        jdbc.update("UPDATE orders SET cargo_tracking_no = 'TK1' WHERE id = ?", order.getId());

        receive(approvedReturn(order, 1));

        assertStock(inA, 8, 0);
    }

    @ParameterizedTest(name = "panelden kapatıldı: {0}, plan iptal edildi: {1}")
    @CsvSource({"false,false,8", "false,true,10", "true,false,8", "true,true,10"})
    @DisplayName("Depoya dönüp yeni bir plana söz verilen mal çıkmış sayılmaz: plan kapanınca düşer, iptal edilince rafta kalır")
    void goodsPromisedToANewPlanStayWithThePlan(boolean closedFromThePanel, boolean cancelled, int after) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 5);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 5));
        Long shipped = handOver(order, null, warehouseA, fridge, 5).transfer().getId();
        bringBack(shipped, 3, TransferReturnOrderOutcome.KEEP_ORDER);
        Long plan = plan(order, warehouseA, fridge, 2).transfer().getId();
        Long request = approvedReturn(order, 2);
        if (closedFromThePanel) {
            changeStatus(order, OrderStatus.RETURNED);
            assertStock(inA, 8, 2);
        }

        receive(request);

        assertStock(inA, 10, 2);
        finish(plan, cancelled);
        assertStock(inA, after, 0);
    }

    @ParameterizedTest(name = "panelden kapatıldı: {0}, sevkiyat iptal edildi: {1}")
    @CsvSource({"false,false,7", "false,true,10", "true,false,7", "true,true,10"})
    @DisplayName("Kalanı yoldayken iade edilen siparişte yoldaki mal, sevkiyat iptal edilirse kaybolmaz")
    void goodsOnTheRoadAreNotLostWhenTheirShipmentIsCancelled(boolean closedFromThePanel, boolean cancelled,
                                                              int after) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 5);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 5));
        handOver(order, null, warehouseA, fridge, 2);
        Long onTheRoad = plan(order, warehouseA, fridge, 3).transfer().getId();
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());
        Long request = approvedReturn(order, 2);
        if (closedFromThePanel) {
            changeStatus(order, OrderStatus.RETURNED);
            assertStock(inA, 8, 3);
        }

        receive(request);

        assertStock(inA, 10, 3);
        finish(onTheRoad, cancelled);
        assertStock(inA, after, 0);
    }

    @ParameterizedTest(name = "panelden kapatıldı: {0}, sevkiyat iptal edildi: {1}")
    @CsvSource({"false,false,6", "false,true,10", "true,false,6", "true,true,10"})
    @DisplayName("Sevkiyatı kapatılmadan müşteriden dönen mal o sevkiyatla çıkmıştır, bir kez geri eklenir")
    void goodsReturnedBeforeTheirShipmentIsClosedAreCountedOnce(boolean closedFromThePanel, boolean cancelled,
                                                                int after) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 5);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 5));
        Long onTheRoad = plan(order, warehouseA, fridge, 5).transfer().getId();
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());
        Long request = approvedReturn(order, 1);
        if (closedFromThePanel) {
            changeStatus(order, OrderStatus.RETURNED);
            assertStock(inA, 9, 4);
        }

        receive(request);

        assertStock(inA, 10, 4);
        finish(onTheRoad, cancelled);
        assertStock(inA, after, 0);
    }

    @ParameterizedTest(name = "{0} adet iade, panelden kapatıldı: {1}, plan iptal edildi: {2}")
    @CsvSource({"1,false,false,9,6", "1,false,true,9,9", "1,true,false,9,6", "1,true,true,9,9",
            "3,false,false,10,8", "3,true,false,10,8"})
    @DisplayName("Kalanı sevkiyat kaydı olmadan çıkmış siparişin planı, bıraktığı malı kapanırken kendisi düşer")
    void aPlanDeductsItsOwnGoodsWhenTheRestLeftWithoutAShipment(int requested, boolean closedFromThePanel,
                                                                boolean cancelled, int received, int after) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 5);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 5));
        Long plan = plan(order, warehouseA, fridge, 3).transfer().getId();
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());
        Long request = approvedReturn(order, requested);
        if (closedFromThePanel) changeStatus(order, OrderStatus.RETURNED);

        receive(request);

        // İstenen adet kayıtsız çıkan 2'yi aşarsa, aşanı plandaki maldır ve siparişte kalır.
        assertStock(inA, received, 3 - Math.max(0, requested - 2));
        finish(plan, cancelled);
        assertStock(inA, after, 0);
        // Tamamlanan plan kendi düştüğü malı bilmeye devam eder; iptal edilen hiçbir şey düşmemiştir.
        assertThat(jdbc.queryForObject("SELECT released_by_order FROM stock_transfer_items "
                + "WHERE stock_transfer_id = ?", Integer.class, plan)).as("siparişin bıraktığı adet")
                .isEqualTo(cancelled ? 0 : 3 - Math.max(0, requested - 2));
    }

    @Test
    @DisplayName("Talepten önce dönüp talepten sonra kaydedilen mal, istenen malın yerine sayılmaz")
    void goodsAreCountedByTheDayTheyCameBackNotTheDayOfEntry() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
        Long shipped = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
        jdbc.update("UPDATE stock_transfers SET completed_date = ? WHERE id = ?",
                LocalDateTime.now().minusDays(3), shipped);
        Long request = approvedReturn(order, 1);
        bringBack(shipped, 2, TransferReturnOrderOutcome.KEEP_ORDER, LocalDateTime.now().minusDays(2));
        assertStock(inA, 9, 2);

        receive(request);

        assertStock(inA, 10, 0);
    }

    @Test
    @DisplayName("Aynı talep aynı anda iki kez teslim alınırsa mal bir kez eklenir")
    void simultaneousReceiptsAddTheGoodsOnce() throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.SHIPPED, share(inA, 3));
        deliverFromPanel(order);
        Long request = approvedReturn(order, 3);
        AtomicInteger refused = new AtomicInteger();
        Runnable receive = () -> {
            try {
                receive(request);
            } catch (WarehouseManagementException e) {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RETURN_INVALID_TRANSITION);
                refused.incrementAndGet();
            }
        };

        together(receive, receive);

        assertStock(inA, 10, 0);
        assertThat(refused).hasValue(1);
    }

    @Test
    @DisplayName("Sevkiyat iadesiyle iade talebi aynı anda alınırsa mal bir kez eklenir")
    void simultaneousReturnsAddTheGoodsOnce() throws Exception {
        for (int round = 0; round < 8; round++) {
            Product fridge = product("Buzdolabı");
            Stock inA = stock(fridge, warehouseA, 10, 3);
            Order order = order(ayse, OrderStatus.PREPARING, share(inA, 3));
            Long shipped = handOver(order, null, warehouseA, fridge, 3).transfer().getId();
            Long request = approvedReturn(order, 3);

            long headStart = round * 15L;
            together(() -> {
                pause(headStart);
                receive(request);
            }, () -> {
                try {
                    bringBack(shipped, 3, TransferReturnOrderOutcome.RETURN_ORDER);
                } catch (WarehouseManagementException e) {
                    assertThat(e).hasMessageContaining("zaten teslim alınmış");
                }
            });

            assertStock(inA, 10, 0);
        }
    }

    // ─── Panelden kapanan sipariş ────────────────────────────────────────────

    @ParameterizedTest
    @EnumSource(value = ReturnStatus.class, names = {"PENDING", "APPROVED", "CARGO_WAITING"})
    @DisplayName("Malı beklenen iade talebi varken panelden kapatılan siparişin müşterideki malı satışa açılmaz")
    void closingAnOrderWithAnAwaitedReturnDoesNotFreeTheCustomersGoods(ReturnStatus waiting) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 5);
        Order order = order(ayse, OrderStatus.SHIPPED, share(inA, 5));
        Long request = approvedReturn(order, 1);
        jdbc.update("UPDATE return_requests SET status = ? WHERE id = ?", waiting.name(), request);

        changeStatus(order, OrderStatus.RETURNED);

        assertStock(inA, 0, 0);
        jdbc.update("UPDATE return_requests SET status = 'APPROVED' WHERE id = ?", request);
        receive(request);
        assertStock(inA, 1, 0);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"SHIPPED", "DELIVERED"})
    @DisplayName("Panelden iade edildi yapılan sipariş malını bırakır, sonraki adım bir daha bırakmaz")
    void closingAsReturnedReleasesTheKeptUnitsOnce(OrderStatus before) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 6);
        order(mehmet, OrderStatus.PREPARING, share(inA, 4));
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 2));
        Long shipped = handOver(order, null, warehouseA, fridge, 2).transfer().getId();
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", before.name(), order.getId());
        bringBack(shipped, 2, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(inA, 10, 6);

        changeStatus(order, OrderStatus.RETURN_REQUESTED);
        assertStock(inA, 10, 6);
        changeStatus(order, OrderStatus.RETURNED);

        assertStock(inA, 10, 4);
        assertThat(openUnits(order)).isZero();
        changeStatus(order, OrderStatus.REFUNDED);
        assertStock(inA, 10, 4);
    }

    @Test
    @DisplayName("Teslim edilmiş siparişin parası iade edilince yeniden ayrılmış malı serbest kalır")
    void closingAsRefundedReleasesTheKeptUnits() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 6);
        order(mehmet, OrderStatus.PREPARING, share(inA, 4));
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 2));
        Long shipped = handOver(order, null, warehouseA, fridge, 2).transfer().getId();
        jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", order.getId());
        bringBack(shipped, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(inA, 9, 5);

        changeStatus(order, OrderStatus.REFUNDED);

        assertStock(inA, 9, 4);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Aynı anda iki kez kapatılan sipariş malını bir kez bırakır")
    void simultaneousClosingsReleaseOnce() throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 6);
        order(mehmet, OrderStatus.PREPARING, share(inA, 4));
        Order order = order(ayse, OrderStatus.RETURN_REQUESTED, share(inA, 2));
        Runnable close = () -> {
            try {
                changeStatus(order, OrderStatus.RETURNED);
            } catch (WarehouseManagementException e) {
                assertThat(e).hasMessageContaining("geçiş yapılamaz");
            }
        };

        together(close, close);

        assertStock(inA, 10, 4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_status_history WHERE order_id = ? "
                + "AND new_status = 'RETURNED'", Integer.class, order.getId())).as("kapanış kaydı").isEqualTo(1);
    }

    // ─── Elle fişle birlikte ─────────────────────────────────────────────────

    @ParameterizedTest(name = "planın makbuzu azaltıldı: {0}")
    @CsvSource({"false,7", "true,8"})
    @DisplayName("İade edilen siparişin planı kendi malını düşmüşse, silinen yanlış fişin adedini devralmaz")
    void aClosedPlanKeepsItsOwnGoodsWhenAMistakenSlipIsDeleted(boolean lowered, int after) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 4);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 4));
        deliverFromPanel(order);
        Long broughtBack = slip(order, fridge, 2);
        Long mistaken = slip(order, fridge, 1);
        bringBack(broughtBack, 2, TransferReturnOrderOutcome.KEEP_ORDER);
        Long plan = plan(order, warehouseA, fridge, 2).transfer().getId();
        receive(approvedReturn(order, 1));
        assertStock(inA, 9, 2);
        finish(plan, false);
        assertStock(inA, 7, 0);
        if (lowered) edit(plan, inA, 1, null);

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(inA, after, 0);
    }

    @Test
    @DisplayName("Yoldayken fiş numarası yazılan sevkiyat da siparişin bıraktığı malı kendisi düşer")
    void aShipmentThatGotASlipNumberOnTheRoadDeductsItsOwnGoods() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 10, 5);
        Order order = order(ayse, OrderStatus.PREPARING, share(inA, 5));
        Long shipment = plan(order, warehouseA, fridge, 3).transfer().getId();
        jdbc.update("UPDATE stock_transfers SET scheduled_delivery_at = NULL WHERE id = ?", shipment);
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());
        edit(shipment, inA, 3, "F-100");
        receive(approvedReturn(order, 1));
        assertStock(inA, 9, 3);

        finish(shipment, false);

        assertStock(inA, 6, 0);
    }

    // ─── Adımlar ─────────────────────────────────────────────────────────────

    /** Geçmişteki bir çıkışın sonradan girilen elle fişi. */
    private Long slip(Order order, Product product, int quantity) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(warehouseA.getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setOrderId(order.getId());
        request.setPaperSlipNo("F-" + System.nanoTime());
        request.setHandedOverAt(LocalDateTime.now().minusDays(9));
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setProductId(product.getId());
        line.setQuantity(quantity);
        request.setItems(List.of(line));
        return handoverService.handOver(request, "admin").transfer().getId();
    }

    private void edit(Long shipment, Stock row, int quantity, String slipNo) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setProductId(row.getProduct().getId());
        line.setStockId(row.getId());
        line.setQuantity(quantity);
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(row.getWarehouse().getId());
        request.setItems(List.of(line));
        request.setPaperSlipNo(slipNo);
        request.setReason("yanlış yazılmış");
        transferService.updateHandoverContents(shipment, request);
    }

    private Long approvedReturn(Order order, int quantity) {
        return approvedReturn(order, orderItemRepository.findByOrderId(order.getId()).get(0), quantity);
    }

    private Long approvedReturn(Order order, OrderItem line, int quantity) {
        Long id = returnService.createReturn(ayse.getId(), order.getOrderNumber(), ReturnReason.CHANGED_MIND, null,
                List.of(new ReturnItemRequest(line.getId(), quantity, null))).getId();
        returnService.approve(id, null);
        return id;
    }

    private ReturnRequest receive(Long returnId) {
        return returnService.markReceived(returnId, null);
    }

    /** Yoldaki sevkiyatı iptal eder ya da tamamlar. */
    private void finish(Long shipment, boolean cancelled) {
        if (cancelled) {
            transferService.cancelTransfer(shipment, "Sipariş iade edildi");
        } else {
            transferService.completeTransfer(shipment, null);
        }
    }

    /** Döndüğü an kaydedilen iade. */
    private void bringBack(Long shipped, int quantity, TransferReturnOrderOutcome outcome) {
        // Veritabanı çıkış saatini yukarı yuvarlayabilir; iade çıkıştan önce görünmesin.
        bringBack(shipped, quantity, outcome, LocalDateTime.now().plusSeconds(1));
        // Hemen ardından açılan talep iadeden sonra kalsın.
        jdbc.update("UPDATE transfer_returns SET returned_at = created_at WHERE stock_transfer_id = ?", shipped);
    }

    private void bringBack(Long shipped, int quantity, TransferReturnOrderOutcome outcome, LocalDateTime returnedAt) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT MIN(id) FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, shipped));
        line.setQuantity(quantity);
        TransferReturnRequest request = new TransferReturnRequest();
        request.setReturnedAt(returnedAt);
        request.setReason(TransferReturnReason.UNDELIVERED);
        request.setOrderOutcome(outcome);
        request.setItems(List.of(line));
        transferService.recordReturn(shipped, request);
    }

    private void deliverFromPanel(Order order) {
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", order.getId());
        changeStatus(order, OrderStatus.DELIVERED);
    }

    private void changeStatus(Order order, OrderStatus status) {
        OrderStatusUpdateRequest request = new OrderStatusUpdateRequest();
        request.setStatus(status);
        adminOrders.updateStatus(order.getId(), request);
    }

    private void deliveredEarlier(Order order) {
        jdbc.update("INSERT INTO order_status_history (order_id, old_status, new_status, changed_by, change_source, "
                + "created_at) VALUES (?, 'SHIPPED', 'DELIVERED', 'admin', 'ADMIN', CURRENT_TIMESTAMP)", order.getId());
    }

    /** İki işin hangisinin önce kilitlediği turdan tura değişsin diye. */
    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void together(Runnable... jobs) throws Exception {
        SecurityContext admin = SecurityContextHolder.getContext();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(jobs.length);
        try {
            List<Future<?>> running = new ArrayList<>();
            for (Runnable job : jobs) {
                running.add(pool.submit(() -> {
                    SecurityContextHolder.setContext(admin);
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

    // ─── Kurulum ve okuma ────────────────────────────────────────────────────

    private Order twoWarehouseOrder(Stock first, int fromFirst, Stock second, int fromSecond) {
        return order(ayse, OrderStatus.PREPARING, new OrderLine(first.getProduct(), fromFirst + fromSecond,
                List.of(allocation(first, fromFirst), allocation(second, fromSecond))));
    }

    /** Siteden verilmiş set siparişi: kalem stok satırı taşımaz, üyeleri snapshot'ta ve paylardadır. */
    private Order setOrder(int sets, AllocationLine... members) {
        Order order = orderRepository.save(newOrder(ayse, OrderStatus.PREPARING));
        setLine(order, sets, members);
        return order;
    }

    private OrderItem setLine(Order order, int sets, AllocationLine... members) {
        OrderItem line = item(order, product("Beyaz Eşya Seti"), sets, null, null, snapshotOf(members));
        allocationService.record(line, List.of(members));
        return line;
    }

    private static Map<String, Object> snapshotOf(AllocationLine... members) {
        List<Map<String, Object>> reserved = new ArrayList<>();
        for (AllocationLine member : members) {
            reserved.add(Map.of("productId", member.productId(), "stockId", member.stockId(),
                    "warehouseId", member.warehouseId(), "quantity", member.quantity()));
        }
        return Map.of("name", "Set", OrderAllocationService.SNAPSHOT_RESERVED_MEMBERS, reserved);
    }

    private Stock consigned(Product product, String owner, int quantity, int reserved) {
        Stock row = stock(product, warehouseA, quantity, reserved);
        jdbc.update("UPDATE stocks SET customer_name = ? WHERE id = ?", owner, row.getId());
        return row;
    }

    private void assertStock(Stock stock, int quantity, int reserved) {
        assertThat(stockRepository.findById(stock.getId()).orElseThrow())
                .as("stok satırı %s: adet, rezerve", stock.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private List<Integer> quantitiesIn(Warehouse warehouse, Product product) {
        return jdbc.queryForList("SELECT quantity FROM stocks WHERE warehouse_id = ? AND product_id = ?",
                Integer.class, warehouse.getId(), product.getId());
    }

    private int openUnits(Order order) {
        return allocationRepository.findByOrderId(order.getId()).stream()
                .mapToInt(OrderStockAllocation::remaining).sum();
    }

    private OrderStatus statusOf(Order order) {
        return orderRepository.findById(order.getId()).orElseThrow().getStatus();
    }
}
