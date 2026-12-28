package com.warehouse.service;

import com.warehouse.dto.StockReservationBreakdownDto;
import com.warehouse.dto.StockReservationBreakdownDto.Line;
import com.warehouse.dto.StockReservationBreakdownDto.Source;
import com.warehouse.entity.Order;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferType;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Rezerve sayısının arkasında kimin olduğu görülmeli.
 *
 * <p>Depocu rezerveyi yalnızca sayı olarak görüyordu: kendi müşterisinin malı mı, başka bir
 * teslimatın mı, yoksa geçmişten kalan sahipsiz bir kayıt mı ayırt edemiyordu. Aynı adet hem
 * siparişte hem sevkiyatında sayılırsa döküm rezerveden fazla çıkar.</p>
 */
class StockReservationServiceTest extends OrderReservationFixture {

    @Autowired private StockReservationService reservations;
    @Autowired private EntityManagerFactory entityManagers;
    @Autowired private MockMvc mockMvc;

    @Test
    @DisplayName("Sipariş, ileri tarihli çıkış ve yoldaki transfer adıyla görünür")
    void breakdownNamesEveryHolder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 2));
        String receiptNo = plan(null, warehouseA, fridge.getProduct(), 1).receipt().getReceiptNo();

        assertBreakdown(fridge, 3, 0,
                tuple(Source.ORDER, order.getOrderNumber(), "Ayşe Yılmaz", 2),
                tuple(Source.SCHEDULED, receiptNo, "Fatma Demir", 1));

        StockTransfer moving = startTransferToB(fridge.getProduct(), 4);
        assertBreakdown(fridge, 7, 0,
                tuple(Source.ORDER, order.getOrderNumber(), "Ayşe Yılmaz", 2),
                tuple(Source.SCHEDULED, receiptNo, "Fatma Demir", 1),
                tuple(Source.IN_TRANSIT, "#" + moving.getId(), null, 4));
    }

    @Test
    @DisplayName("Kimsenin tutmadığı rezerve kaynağı bulunamadı olarak çıkar")
    void leftoverReservationIsReportedAsUnexplained() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 5);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 3));

        assertBreakdown(fridge, 5, 2, tuple(Source.ORDER, order.getOrderNumber(), "Ayşe Yılmaz", 3));
    }

    @Test
    @DisplayName("Rezerve elle düşürüldüyse sahipler yine görünür, sahipsiz adet eksiye düşmez")
    void holdersBeyondTheReservationAreStillNamed() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 3));

        assertBreakdown(fridge, 1, 0, tuple(Source.ORDER, order.getOrderNumber(), "Ayşe Yılmaz", 3));
    }

    @Test
    @DisplayName("Sevkiyatın sahiplendiği sipariş payı bir kez sayılır; aynı ürünün satırları birleşir")
    void aClaimedShareIsCountedOnce() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 3);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 3));

        plan(order, warehouseA, fridge.getProduct(), 2);
        assertBreakdown(fridge, 3, 0, tuple(Source.ORDER, order.getOrderNumber(), "Ayşe Yılmaz", 3));

        String receiptNo = plan(order, warehouseA, fridge.getProduct(), 2, 2).receipt().getReceiptNo();
        assertBreakdown(fridge, 6, 0,
                tuple(Source.ORDER, order.getOrderNumber(), "Ayşe Yılmaz", 3),
                tuple(Source.SCHEDULED, receiptNo, "Fatma Demir", 3));
    }

    @Test
    @DisplayName("Pay kaydı olmayan eski sipariş de adıyla görünür ve döküm açmak kayıt yazmaz")
    void anOldOpenOrderIsNamedWithoutWriting() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        Order old = oldOrder(mehmet, OrderStatus.PREPARING, fridge, 2);
        oldOrder(ayse, OrderStatus.DELIVERED, fridge, 1);

        assertBreakdown(fridge, 2, 0, tuple(Source.ORDER, old.getOrderNumber(), "Mehmet Kaya", 2));
        assertThat(allocationRepository.findByOrderId(old.getId())).isEmpty();
    }

    @Test
    @DisplayName("Kargodayken iade istenmiş siparişin malı hâlâ ayrılmıştır")
    void aReturnRequestedBeforeDeliveryStillHolds() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 1);
        Order old = oldOrder(mehmet, OrderStatus.RETURN_REQUESTED, fridge, 1);

        assertBreakdown(fridge, 1, 0, tuple(Source.ORDER, old.getOrderNumber(), "Mehmet Kaya", 1));
    }

    @Test
    @DisplayName("Çok satır tek seferde sorulur, sorgu sayısı satırla artmaz")
    void manyRowsAreReadWithTheSameNumberOfQueries() {
        List<Long> stockIds = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Stock row = stock(product("Ürün " + i), warehouseA, 9, 1);
            order(ayse, OrderStatus.PAID, share(row, 1));
            plan(null, warehouseA, row.getProduct(), 1);
            stockIds.add(row.getId());
        }

        long one = queriesFor(stockIds.subList(0, 1));
        long four = queriesFor(stockIds);

        assertThat(reservations.holdersOf(stockIds)).containsOnlyKeys(stockIds)
                .allSatisfy((id, lines) -> assertThat(lines).hasSize(2));
        assertThat(four).as("4 satırın sorgu sayısı").isEqualTo(one);
        assertThat(reservations.holdersOf(List.of())).isEmpty();
    }

    @Test
    @DisplayName("Uç, dökümü JSON olarak verir; olmayan satır 404 döner")
    void theEndpointServesTheBreakdown() throws Exception {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 9, 2);
        order(ayse, OrderStatus.PAID, share(fridge, 1));

        mockMvc.perform(get("/api/admin/stocks/{id}/reservations", fridge.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reserved").value(2))
                .andExpect(jsonPath("$.unexplained").value(1))
                .andExpect(jsonPath("$.lines[0].source").value("ORDER"))
                .andExpect(jsonPath("$.lines[0].quantity").value(1));
        mockMvc.perform(get("/api/admin/stocks/{id}/reservations", Long.MAX_VALUE))
                .andExpect(status().isNotFound());
    }

    private void assertBreakdown(Stock stock, int reserved, int unexplained,
                                 org.assertj.core.groups.Tuple... holders) {
        StockReservationBreakdownDto breakdown = reservations.breakdown(stock.getId());
        assertThat(breakdown.lines())
                .extracting(Line::source, Line::reference, Line::customerName, Line::quantity)
                .containsExactly(holders);
        assertThat(breakdown.reserved()).as("rezerve").isEqualTo(reserved);
        assertThat(breakdown.unexplained()).as("kaynağı bulunamayan").isEqualTo(unexplained);
    }

    /** Sayaç bütün uygulamayı sayar; arka plan işleri yalnızca ekleyebildiği için en azı alınır. */
    private long queriesFor(List<Long> stockIds) {
        Statistics statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        return IntStream.range(0, 10).mapToLong(i -> {
            long before = statistics.getPrepareStatementCount();
            reservations.holdersOf(stockIds);
            return statistics.getPrepareStatementCount() - before;
        }).min().orElseThrow();
    }

    private StockTransfer startTransferToB(Product product, int quantity) {
        StockTransfer transfer = new StockTransfer();
        transfer.setSourceWarehouse(warehouseA);
        transfer.setDestinationWarehouse(warehouseB);
        transfer.setTransferType(TransferType.WAREHOUSE);
        transfer.setDriverName("Ahmet Yılmaz");
        transfer.setDriverTcId("12345678901");
        transfer.setDriverPhone("05551234567");
        transfer.setVehiclePlate("51 ATS 303");
        transfer.setTransferDate(LocalDateTime.now());
        StockTransferItem item = new StockTransferItem();
        item.setProduct(product);
        item.setQuantity(quantity);
        transfer.addItem(item);
        return transferService.startTransfer(transferService.createTransfer(transfer).getId());
    }
}
