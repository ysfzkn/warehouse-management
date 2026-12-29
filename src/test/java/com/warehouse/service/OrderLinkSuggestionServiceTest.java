package com.warehouse.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.warehouse.dto.OrderLinkSuggestionDto;
import com.warehouse.dto.OrderLinkSuggestionRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.util.OrderStatusHistoryFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Makbuz formu, seçilen malı ayırmış siparişleri göstermeli ki makbuz siparişe bağlanabilsin.
 *
 * <p>Bağlanamayan makbuz stoğu bir kez kendisi, bir kez de sipariş teslim edilince düşürüyordu.
 * Önerilen adet sunucunun gerçekten kabul edeceği adet olmalı; yoksa form olmayan malı var
 * gösterir.</p>
 */
class OrderLinkSuggestionServiceTest extends OrderReservationFixture {

    @Autowired private OrderLinkSuggestionService suggestions;
    @Autowired private OrderStatusHistoryRepository historyRepository;
    @Autowired private TransactionTemplate transactions;
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper json;

    @Test
    @DisplayName("Telefonu eşleşen sipariş yazımı ne olursa olsun üstte, kalanlar eskiden yeniye")
    void phoneMatchesComeFirstWhateverTheFormat() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 3);
        Order newer = order(mehmet, OrderStatus.PAID, share(fridge, 1));
        Order older = order(mehmet, OrderStatus.PAID, share(fridge, 1));
        Order matching = order(ayse, OrderStatus.PAID, share(fridge, 1));
        placedAt(older, LocalDateTime.now().minusDays(9));
        placedAt(newer, LocalDateTime.now().minusDays(2));

        List<OrderLinkSuggestionDto> found = suggestions.suggest(request("0555 987 65 43", fridge.getProduct()));

        assertThat(found).extracting(OrderLinkSuggestionDto::orderId, OrderLinkSuggestionDto::phoneMatches)
                .containsExactly(tuple(matching.getId(), true), tuple(older.getId(), false),
                        tuple(newer.getId(), false));
        assertThat(found.get(0).customerName()).isEqualTo("Ayşe Yılmaz");
        assertThat(found.get(0).orderNumber()).isEqualTo(matching.getOrderNumber());
    }

    @Test
    @DisplayName("Teslimat adresindeki telefon da eşleşir")
    void thePhoneOnTheShippingAddressAlsoMatches() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        Order gift = order(mehmet, OrderStatus.PAID, share(fridge, 1));
        transactions.executeWithoutResult(tx -> orderRepository.findById(gift.getId()).orElseThrow()
                .setShippingAddressSnapshot(Map.of("city", "Niğde", "phone", "0 (555) 987 65 43")));

        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct())))
                .extracting(OrderLinkSuggestionDto::phoneMatches).containsExactly(true);
        assertThat(suggestions.hasPhoneMatch(List.of(fridge.getProduct().getId()), PHONE)).isTrue();
    }

    @Test
    @DisplayName("Ödemesi beklenen sipariş görünür ama bağlanamaz")
    void unpaidOrderIsListedButCannotBeLinked() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order unpaid = order(mehmet, OrderStatus.PENDING_PAYMENT, share(fridge, 1));
        Order paid = order(mehmet, OrderStatus.PAID, share(fridge, 1));

        assertThat(suggestions.suggest(request(null, fridge.getProduct())))
                .extracting(OrderLinkSuggestionDto::orderId, OrderLinkSuggestionDto::status,
                        OrderLinkSuggestionDto::linkable, OrderLinkSuggestionDto::blockReason)
                .containsExactly(
                        tuple(unpaid.getId(), OrderStatus.PENDING_PAYMENT, false, "Önce ödemeyi onaylayın"),
                        tuple(paid.getId(), OrderStatus.PAID, true, null));
    }

    @Test
    @DisplayName("Karar gerektiren eşleşme: ödenmemiş sipariş de sayılır, başka ürün ve telefon sayılmaz")
    void hasPhoneMatchFollowsTheSameRuleAsTheList() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        Stock oven = stock(product("Fırın"), warehouseA, 9, 0);
        order(ayse, OrderStatus.PENDING_PAYMENT, share(fridge, 1));
        List<Long> fridgeId = List.of(fridge.getProduct().getId());

        assertThat(suggestions.hasPhoneMatch(fridgeId, "0555 987 65 43")).isTrue();
        assertThat(suggestions.hasPhoneMatch(fridgeId, OTHER_PHONE)).isFalse();
        assertThat(suggestions.hasPhoneMatch(fridgeId, null)).isFalse();
        assertThat(suggestions.hasPhoneMatch(List.of(oven.getProduct().getId()), PHONE)).isFalse();
        assertThat(suggestions.hasPhoneMatch(List.of(), PHONE)).isFalse();
    }

    @Test
    @DisplayName("Ayrılmış malı kalmayan sipariş önerilmez")
    void orderWithNothingLeftIsNotSuggested() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order gone = order(ayse, OrderStatus.PAID, share(fridge, 1));
        handOver(gone, null, warehouseA, fridge.getProduct(), 1);
        jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", gone.getId());
        Order cancelled = order(ayse, OrderStatus.PAID, share(fridge, 1));
        allocationService.releaseRemaining(cancelled, "iptal");

        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct()))).isEmpty();
        assertThat(suggestions.suggest(requestFor(gone))).isEmpty();
        assertThat(suggestions.hasPhoneMatch(List.of(fridge.getProduct().getId()), PHONE)).isFalse();
    }

    @Test
    @DisplayName("Yoldaki sevkiyata söz verilmiş adet yeniden önerilmez")
    void unitsPromisedToAnotherShipmentAreNotOffered() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 3);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 3));

        plan(order, warehouseA, fridge.getProduct(), 2);
        assertThat(remaining(order)).containsExactly(1);
        assertThat(allocationService.claimable(order.getId(), fridge.getProduct().getId(), null)).isEqualTo(1);

        plan(order, warehouseA, fridge.getProduct(), 1);
        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct()))).isEmpty();
    }

    @Test
    @DisplayName("İki depodan ayrılan ürün depo depo görünür, söz verilen kendi deposundan düşer")
    void unitsAreListedPerWarehouse() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 2);
        Stock inB = stock(fridge, warehouseB, 5, 2);
        Order order = order(ayse, OrderStatus.PAID,
                new OrderLine(fridge, 4, List.of(allocation(inA, 2), allocation(inB, 2))));
        plan(order, warehouseB, fridge, 1);

        assertThat(suggestions.suggest(request(PHONE, fridge)).get(0).lines())
                .extracting(OrderLinkSuggestionDto.Line::productId, OrderLinkSuggestionDto.Line::productName,
                        OrderLinkSuggestionDto.Line::remaining, OrderLinkSuggestionDto.Line::warehouseName)
                .containsExactly(tuple(fridge.getId(), "Buzdolabı", 2, warehouseA.getName()),
                        tuple(fridge.getId(), "Buzdolabı", 1, warehouseB.getName()));
        assertThat(allocationService.claimable(order.getId(), fridge.getId(), null)).isEqualTo(3);
    }

    @Test
    @DisplayName("Ürünle aranınca yalnızca o ürün, sipariş numarasıyla aranınca bütün kalemler gelir")
    void askingForOneOrderSkipsTheProductFilter() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Stock oven = stock(product("Fırın"), warehouseA, 9, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1), share(oven, 1));
        order(ayse, OrderStatus.PAID, share(fridge, 1));

        assertThat(suggestions.suggest(request(null, oven.getProduct())).get(0).lines())
                .extracting(OrderLinkSuggestionDto.Line::productName).containsExactly("Fırın");
        OrderLinkSuggestionRequest request = requestFor(order);
        request.setProductIds(List.of(oven.getProduct().getId()));
        List<OrderLinkSuggestionDto> found = suggestions.suggest(request);
        assertThat(found).extracting(OrderLinkSuggestionDto::orderId).containsExactly(order.getId());
        assertThat(found.get(0).lines()).extracting(OrderLinkSuggestionDto.Line::productName)
                .containsExactly("Buzdolabı", "Fırın");
        assertThat(suggestions.suggest(new OrderLinkSuggestionRequest())).isEmpty();
    }

    @Test
    @DisplayName("Teslim edilmiş sipariş yalnızca istenince ve makbuzu kesilmemiş adediyle gelir")
    void deliveredOrdersAppearOnlyWhenAsked() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 3);
        Order order = order(ayse, OrderStatus.SHIPPED, share(fridge, 3));
        handOver(order, null, warehouseA, fridge.getProduct(), 1);
        allocationService.deliverRemaining(order);
        jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", order.getId());

        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct()))).isEmpty();
        assertThat(suggestions.suggest(requestFor(order))).isEmpty();

        for (OrderLinkSuggestionRequest request
                : List.of(request(PHONE, fridge.getProduct()), requestFor(order))) {
            request.setIncludeDelivered(true);
            List<OrderLinkSuggestionDto> found = suggestions.suggest(request);
            assertThat(found).extracting(OrderLinkSuggestionDto::status, OrderLinkSuggestionDto::linkable)
                    .containsExactly(tuple(OrderStatus.DELIVERED, true));
            assertThat(found.get(0).lines()).extracting(OrderLinkSuggestionDto.Line::remaining).containsExactly(2);
        }
    }

    @Test
    @DisplayName("Pay kaydından önce teslim edilmiş siparişin fişi de sonradan girilebilir")
    void anOldDeliveredOrderIsFoundWhenAsked() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 0);
        Order order = oldOrder(ayse, OrderStatus.DELIVERED, fridge, 2);
        historyRepository.save(OrderStatusHistoryFactory.create(
                order, OrderStatus.SHIPPED, OrderStatus.DELIVERED, "admin", "ADMIN_PANEL", null));
        OrderLinkSuggestionRequest request = request(PHONE, fridge.getProduct());
        request.setIncludeDelivered(true);

        assertThat(suggestions.suggest(request)).flatExtracting(OrderLinkSuggestionDto::lines)
                .extracting(line -> ((OrderLinkSuggestionDto.Line) line).remaining()).containsExactly(2);
        assertThat(suggestions.suggest(request)).as("ikinci açılışta da aynı").hasSize(1);
        assertThat(stockRepository.findById(fridge.getId()).orElseThrow().getReservedQuantity()).isZero();
    }

    @Test
    @DisplayName("Teslim edilmiş görünen ama bir kısmı hâlâ ayrılmış eski sipariş istenmeden de önerilir")
    void anOldPartlyShippedOrderIsSuggestedWithItsWaitingUnits() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order order = oldOrder(ayse, OrderStatus.DELIVERED, fridge, 3);
        historyRepository.save(OrderStatusHistoryFactory.create(order, OrderStatus.SHIPPED,
                OrderStatus.DELIVERED, "admin", OrderAllocationService.SHIPMENT_SOURCE, null));
        Long shipped = handOver(null, null, warehouseA, fridge.getProduct(), 1).transfer().getId();
        jdbc.update("UPDATE stock_transfers SET order_id = ? WHERE id = ?", order.getId(), shipped);

        assertThat(suggestions.hasPhoneMatch(List.of(fridge.getProduct().getId()), PHONE)).isTrue();
        assertThat(remaining(order)).as("sipariş numarasıyla").containsExactly(2);
        assertThat(suggestions.suggest(withDelivered(request(PHONE, fridge.getProduct()))))
                .as("teslim edilmişler de istenince iki kez görünmez").hasSize(1);
    }

    @Test
    @DisplayName("Eski kısmi sipariş numarasıyla ilk kez açılınca da kalan adedi görünür")
    void anOldPartlyShippedOrderIsFoundByItsOwnNumber() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order order = oldOrder(ayse, OrderStatus.DELIVERED, fridge, 3);
        historyRepository.save(OrderStatusHistoryFactory.create(order, OrderStatus.SHIPPED,
                OrderStatus.DELIVERED, "admin", OrderAllocationService.SHIPMENT_SOURCE, null));
        Long shipped = handOver(null, null, warehouseA, fridge.getProduct(), 1).transfer().getId();
        jdbc.update("UPDATE stock_transfers SET order_id = ? WHERE id = ?", order.getId(), shipped);

        assertThat(remaining(order)).containsExactly(2);
    }

    @Test
    @DisplayName("Teslim edilmiş siparişte açık kalan pay ile teslimde çıkan adet tek satırda toplanır")
    void openAndDeliveredUnitsOfOneWarehouseAreOneLine() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        Order order = order(ayse, OrderStatus.DELIVERED, share(fridge, 3));
        jdbc.update("UPDATE order_stock_allocations SET shipped_quantity = 2 WHERE stock_id = ?", fridge.getId());
        OrderLinkSuggestionRequest request = requestFor(order);
        request.setIncludeDelivered(true);

        assertThat(suggestions.suggest(request).get(0).lines())
                .extracting(OrderLinkSuggestionDto.Line::remaining).containsExactly(3);
    }

    /** Form, teslimde düşmüş adet için "stoktan düşmüştü" der; ayrılmış duran adet ise çıkınca düşer. */
    @Test
    @DisplayName("Teslimde stoktan düşmüş adet, geri gelip yeniden ayrılmış olandan ayırt edilir")
    void deductedUnitsAreToldApartFromReservedOnes() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 9, 3);
        Stock inB = stock(fridge, warehouseB, 9, 1);
        Order delivered = order(ayse, OrderStatus.DELIVERED,
                new OrderLine(fridge, 4, List.of(allocation(inA, 3), allocation(inB, 1))));
        jdbc.update("UPDATE order_stock_allocations SET shipped_quantity = 2 WHERE stock_id = ?", inA.getId());
        Order open = order(ayse, OrderStatus.PAID, share(inB, 1));

        assertThat(suggestions.suggest(withDelivered(requestFor(delivered))))
                .flatExtracting(OrderLinkSuggestionDto::lines).as("sipariş numarasıyla")
                .containsExactly(line(fridge, 3, warehouseA, 2), line(fridge, 1, warehouseB, 0));
        assertThat(suggestions.suggest(withDelivered(request(PHONE, fridge))))
                .extracting(OrderLinkSuggestionDto::orderId, OrderLinkSuggestionDto::lines).as("ürünle")
                .containsExactlyInAnyOrder(
                        tuple(delivered.getId(), List.of(line(fridge, 3, warehouseA, 2), line(fridge, 1, warehouseB, 0))),
                        tuple(open.getId(), List.of(line(fridge, 1, warehouseB, 0))));
    }

    @Test
    @DisplayName("Yoldaki plana söz verilmiş adet, sipariş panelden teslim edilse de yeniden önerilmez; makbuzu söylenir")
    void unitsOnTheRoadAreNotOfferedAfterTheOrderIsDelivered() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 2));
        String receiptNo = plan(order, warehouseA, fridge.getProduct(), 2).receipt().getReceiptNo();
        deliverFromPanel(order);

        assertThat(suggestions.suggest(withDelivered(request(PHONE, fridge.getProduct())))).as("ürünle")
                .singleElement().satisfies(found -> {
                    assertThat(found.linkable()).isFalse();
                    assertThat(found.lines()).isEmpty();
                    assertThat(found.blockReason()).contains(receiptNo);
                });
        assertThat(suggestions.suggest(withDelivered(requestFor(order)))).as("sipariş numarasıyla").isEmpty();
    }

    /** Seçenek yalnızca elle fişte ve müşterinin kendi siparişinde anlamlıdır; başka yerde kalabalık olurdu. */
    @Test
    @DisplayName("Malı makbuzda yazılı sipariş yalnızca elle fişe ve telefonu eşleşince, nedeniyle gösterilir")
    void anOrderAlreadyOnAReceiptIsShownOnlyForItsOwnSlip() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 5);
        Order covered = order(ayse, OrderStatus.PAID, share(fridge, 2));
        plan(covered, warehouseA, fridge.getProduct(), 2);
        Order partlyCovered = order(ayse, OrderStatus.PAID, share(fridge, 2));
        plan(partlyCovered, warehouseA, fridge.getProduct(), 1);
        Order other = order(mehmet, OrderStatus.PAID, share(fridge, 1));

        assertThat(suggestions.suggest(withDelivered(request(PHONE, fridge.getProduct()))))
                .extracting(OrderLinkSuggestionDto::orderId, OrderLinkSuggestionDto::phoneMatches,
                        OrderLinkSuggestionDto::linkable)
                .containsExactly(tuple(partlyCovered.getId(), true, true), tuple(covered.getId(), true, false),
                        tuple(other.getId(), false, true));
        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct()))).as("fişsiz makbuz")
                .extracting(OrderLinkSuggestionDto::orderId).containsExactly(partlyCovered.getId(), other.getId());
        assertThat(suggestions.suggest(withDelivered(request(OTHER_PHONE, fridge.getProduct()))))
                .as("başka telefon").extracting(OrderLinkSuggestionDto::orderId)
                .containsExactlyInAnyOrder(partlyCovered.getId(), other.getId());
    }

    @Test
    @DisplayName("Teslim edilmiş siparişte kalan adet, yoldaki planın deposundan değil öbür depodan görünür")
    void theWarehouseOfThePlanIsNotOfferedAfterDelivery() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 2);
        Stock inB = stock(fridge, warehouseB, 5, 2);
        Order order = order(ayse, OrderStatus.PAID,
                new OrderLine(fridge, 4, List.of(allocation(inA, 2), allocation(inB, 2))));
        plan(order, warehouseA, fridge, 2);
        deliverFromPanel(order);

        assertThat(suggestions.suggest(withDelivered(requestFor(order)))).hasSize(1).first()
                .extracting(OrderLinkSuggestionDto::lines).asList()
                .containsExactly(new OrderLinkSuggestionDto.Line(
                        fridge.getId(), "Buzdolabı", 2, warehouseB.getName(), 2));
    }

    @Test
    @DisplayName("Açık payı aşan söz, teslimle çıkmış adetten bir kez düşer")
    void claimsBeyondTheOpenShareReduceTheDeliveredUnitsOnce() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 4);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 4));
        plan(order, warehouseA, fridge.getProduct(), 3);
        jdbc.update("UPDATE order_stock_allocations SET shipped_quantity = 2 WHERE stock_id = ?", fridge.getId());
        jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", order.getId());

        assertThat(suggestions.suggest(withDelivered(requestFor(order))))
                .flatExtracting(OrderLinkSuggestionDto::lines)
                .extracting(line -> ((OrderLinkSuggestionDto.Line) line).remaining())
                .as("açık 2 + teslimle çıkan 2 - söz verilen 3").containsExactly(1);
    }

    @Test
    @DisplayName("Teslim edilmiş siparişler açık siparişi listeden itmez, kendi içinde en yenisi önce gelir")
    void deliveredOrdersDoNotPushOutOpenOnes() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 50, 23);
        LocalDateTime lastYear = LocalDateTime.now().minusYears(1);
        for (int i = 0; i < 21; i++) {
            Order old = order(ayse, OrderStatus.SHIPPED, share(fridge, 1));
            deliverFromPanel(old);
            placedAt(old, lastYear.plusDays(i));
        }
        Order recent = order(ayse, OrderStatus.SHIPPED, share(fridge, 1));
        deliverFromPanel(recent);
        Order open = order(mehmet, OrderStatus.PAID, share(fridge, 1));

        List<OrderLinkSuggestionDto> unmatched =
                suggestions.suggest(withDelivered(request(null, fridge.getProduct())));
        assertThat(unmatched).as("telefon yazılmadı: önce açık, sonra en yeni teslim edilen")
                .extracting(OrderLinkSuggestionDto::orderId).startsWith(open.getId(), recent.getId());
        assertThat(unmatched).as("1 açık, en çok 20 teslim edilmiş").hasSize(21);

        assertThat(suggestions.suggest(withDelivered(request(PHONE, fridge.getProduct()))))
                .as("telefonu eşleşen 22 teslim edilmiş sipariş, eşleşmeyen açık siparişi gizlemez")
                .extracting(OrderLinkSuggestionDto::orderId).startsWith(recent.getId()).endsWith(open.getId());
    }

    @Test
    @DisplayName("Aynı telefonun açık siparişi, teslim edilmişlerinden önce gelir")
    void theOpenOrderOfARepeatBuyerComesFirst() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order delivered = order(ayse, OrderStatus.SHIPPED, share(fridge, 1));
        deliverFromPanel(delivered);
        placedAt(delivered, LocalDateTime.now().minusYears(1));
        Order open = order(ayse, OrderStatus.PAID, share(fridge, 1));

        assertThat(suggestions.suggest(withDelivered(request(PHONE, fridge.getProduct()))))
                .extracting(OrderLinkSuggestionDto::orderId).containsExactly(open.getId(), delivered.getId());
    }

    @Test
    @DisplayName("Çok sayıda kapanmış sipariş, sıradaki uygun teslim edilmiş siparişi gizlemez")
    void coveredDeliveredOrdersDoNotHideTheNextOne() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 50, 23);
        for (int i = 0; i < 22; i++) {
            Order covered = order(ayse, OrderStatus.PAID, share(fridge, 1));
            handOver(covered, null, warehouseA, fridge.getProduct(), 1);
            jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", covered.getId());
        }
        Order open = order(ayse, OrderStatus.SHIPPED, share(fridge, 1));
        allocationService.deliverRemaining(open);
        jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", open.getId());
        OrderLinkSuggestionRequest request = request(PHONE, fridge.getProduct());
        request.setIncludeDelivered(true);

        List<OrderLinkSuggestionDto> found = suggestions.suggest(request);

        assertThat(found.get(0).orderId()).as("en üstteki").isEqualTo(open.getId());
        assertThat(found).filteredOn(OrderLinkSuggestionDto::linkable).as("bağlanabilenler").hasSize(1);
        assertThat(suggestions.receiptWarning(request.getProductIds(), PHONE)).get().asString()
                .as("22 makbuzun hepsi sayılmaz").contains(" ve diğerleri. Fiş aynı").hasSizeLessThan(400);
    }

    @Test
    @DisplayName("En çok 20 sipariş döner; telefonu eşleşen en yeni sipariş bile dışarıda kalmaz")
    void atMostTwentyOrdersAreReturned() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 50, 22);
        for (int i = 0; i < 21; i++) order(mehmet, OrderStatus.PAID, share(fridge, 1));
        Order matching = order(ayse, OrderStatus.PAID, share(fridge, 1));

        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct())))
                .hasSize(20).first().extracting(OrderLinkSuggestionDto::orderId).isEqualTo(matching.getId());
    }

    @Test
    @DisplayName("Payı kayıtsız eski açık sipariş ve set üyesi de önerilir; form açmak kayıt yazmaz")
    void oldOpenOrdersAreSuggestedWithoutWriting() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        Stock oven = stock(product("Fırın"), warehouseB, 9, 2);
        Order single = oldOrder(ayse, OrderStatus.PREPARING, fridge, 1);
        Order bundle = orderRepository.save(newOrder(ayse, OrderStatus.PAID));
        item(bundle, product("Set"), 1, null, null, Map.of("name", "Set",
                OrderAllocationService.SNAPSHOT_RESERVED_MEMBERS, List.of(Map.of(
                        "productId", oven.getProduct().getId(), "stockId", oven.getId(),
                        "warehouseId", warehouseB.getId(), "quantity", 2))));

        assertThat(suggestions.suggest(request(PHONE, fridge.getProduct(), oven.getProduct())))
                .extracting(OrderLinkSuggestionDto::orderId).containsExactly(single.getId(), bundle.getId());
        assertThat(remaining(bundle)).containsExactly(2);
        assertThat(allocationRepository.findByOrderId(single.getId())).isEmpty();
        assertThat(allocationService.claimable(bundle.getId(), oven.getProduct().getId(), null)).isEqualTo(2);
    }

    @Test
    @DisplayName("Sipariş başka işlemde kilitliyken form beklemeden açılır")
    void openingTheFormDoesNotWaitForASale() throws Exception {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));
        Order old = oldOrder(ayse, OrderStatus.PAID, fridge, 1);

        int found = transactions.execute(tx -> {
            orderRepository.findByIdForUpdate(order.getId());
            orderRepository.findByIdForUpdate(old.getId());
            stockRepository.findAllByIdForUpdate(List.of(fridge.getId()));
            return CompletableFuture.supplyAsync(() ->
                            suggestions.suggest(request(PHONE, fridge.getProduct())).size())
                    .orTimeout(5, TimeUnit.SECONDS).join();
        });

        assertThat(found).isEqualTo(2);
    }

    @Test
    @DisplayName("Yanıtta telefon ve tutar yok, istek nesnesi telefonu günlüğe sızdırmaz")
    void responseCarriesNoPhoneOrPrice() throws Exception {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        order(ayse, OrderStatus.PAID, share(fridge, 1));
        OrderLinkSuggestionRequest request = request("0555 987 65 43", fridge.getProduct());

        String body = mockMvc.perform(post("/api/admin/stock-transfers/order-suggestions")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        Map<?, ?> suggestion = (Map<?, ?>) json.readValue(body, List.class).get(0);
        assertThat(suggestion.keySet()).map(Object::toString).containsExactlyInAnyOrder("orderId", "orderNumber",
                "customerName", "status", "phoneMatches", "linkable", "blockReason", "lines");
        assertThat(((Map<?, ?>) ((List<?>) suggestion.get("lines")).get(0)).keySet()).map(Object::toString)
                .containsExactlyInAnyOrder("productId", "productName", "remaining", "warehouseName",
                        "deductedByOrder");
        assertThat(body).doesNotContain("5559876543", "987 65 43");
        assertThat(request.toString()).doesNotContain("987");
    }

    private List<Integer> remaining(Order order) {
        return suggestions.suggest(requestFor(order)).stream()
                .flatMap(found -> found.lines().stream()).map(OrderLinkSuggestionDto.Line::remaining).toList();
    }

    private static OrderLinkSuggestionDto.Line line(Product product, int remaining, Warehouse warehouse,
                                                    int deductedByOrder) {
        return new OrderLinkSuggestionDto.Line(
                product.getId(), product.getName(), remaining, warehouse.getName(), deductedByOrder);
    }

    private void deliverFromPanel(Order order) {
        allocationService.deliverRemaining(order);
        jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", order.getId());
    }

    private static OrderLinkSuggestionRequest withDelivered(OrderLinkSuggestionRequest request) {
        request.setIncludeDelivered(true);
        return request;
    }

    private static OrderLinkSuggestionRequest requestFor(Order order) {
        OrderLinkSuggestionRequest request = new OrderLinkSuggestionRequest();
        request.setOrderId(order.getId());
        return request;
    }

    private static OrderLinkSuggestionRequest request(String phone, Product... products) {
        OrderLinkSuggestionRequest request = new OrderLinkSuggestionRequest();
        request.setProductIds(java.util.Arrays.stream(products).map(Product::getId).toList());
        request.setCustomerPhone(phone);
        return request;
    }
}
