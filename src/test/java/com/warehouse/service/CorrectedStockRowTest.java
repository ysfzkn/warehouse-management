package com.warehouse.service;

import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.enums.TransferStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stok Ayarları'ndan deposu ya da ürünü düzeltilen satır aynı satırdır; sevkiyat onu numarasıyla bulmalı.
 *
 * <p>Satır yalnızca sevkiyatın eski deposunda ve kalemin eski ürünüyle aranıyordu. Düzeltilmiş satır
 * silinmiş sayılıyor, kullanıcı "silindi" ya da "tamamlandı" görürken stok hiç oynamıyordu.</p>
 */
class CorrectedStockRowTest extends OrderReservationFixture {

    @Autowired private StockService stockService;

    @Test
    @DisplayName("Deposu düzeltilen satırdan çıkan makbuz silinince mal o satıra döner")
    void deletingAReceiptRestoresARowMovedToAnotherWarehouse() {
        Product fridge = product("Buzdolabı");
        Stock row = stock(fridge, warehouseA, 10, 0);
        Long receipt = handOver(null, null, warehouseA, fridge, 3).transfer().getId();
        moveTo(row, warehouseB);
        Stock openedLater = stock(fridge, warehouseA, 5, 0);

        transferService.deleteTransfer(receipt, "kod");

        assertStock(row, 10, 0);
        assertStock(openedLater, 5, 0);
    }

    @Test
    @DisplayName("Mükerrer bağlı makbuz silinince siparişin payı, deposu düzeltilen satırda yeniden kapanır")
    void deletingALinkedDuplicateHandsTheShareOver() {
        Product fridge = product("Buzdolabı");
        Stock row = stock(fridge, warehouseA, 10, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(row, 3));
        Long first = handOver(order, null, warehouseA, fridge, 2).transfer().getId();
        handOver(order, null, warehouseA, fridge, 1);
        moveTo(row, warehouseB);

        transferService.deleteTransfer(first, "kod");

        assertStock(row, 9, 2);
        assertThat(openUnits(order)).isEqualTo(2);
    }

    @Test
    @DisplayName("Ürünü düzeltilen satırdaki planlı teslimat kapanınca stok ve rezerve düşer")
    void closingAPlanTakesTheGoodsFromACorrectedRow() {
        Product wrong = product("Buzdolabı X");
        Stock row = stock(wrong, warehouseA, 10, 0);
        Long planned = plan(null, warehouseA, wrong, 3).transfer().getId();
        correctProduct(row, product("Buzdolabı Y"));
        Stock openedLater = stock(wrong, warehouseA, 5, 0);

        transferService.completeScheduledDelivery(planned, null, List.of());

        assertThat(transferService.getTransferByIdOrThrow(planned).getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertStock(row, 7, 0);
        assertStock(openedLater, 5, 0);
    }

    @Test
    @DisplayName("Bağlı planın satırı düzeltilse de siparişin kalan payı eksik sayılmaz")
    void theOrdersOwnShareIsNotAShortageOnACorrectedRow() {
        Product wrong = product("Buzdolabı X");
        Stock row = stock(wrong, warehouseA, 2, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(row, 3));
        Long planned = plan(order, warehouseA, wrong, 2).transfer().getId();
        jdbc.update("UPDATE stocks SET product_id = ? WHERE id = ?", product("Buzdolabı Y").getId(), row.getId());

        transferService.completeScheduledDelivery(planned, null, List.of());

        assertStock(row, 0, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @ParameterizedTest(name = "silinerek: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Ürünü düzeltilen satırdaki plan vazgeçilince kendi rezervesini bırakır")
    void droppingAPlanReleasesItsReservationOnACorrectedRow(boolean delete) {
        Product wrong = product("Buzdolabı X");
        Stock row = stock(wrong, warehouseA, 10, 2);
        order(mehmet, OrderStatus.PREPARING, share(row, 2));
        Long planned = plan(null, warehouseA, wrong, 3).transfer().getId();
        assertStock(row, 10, 5);
        correctProduct(row, product("Buzdolabı Y"));

        if (delete) {
            transferService.deleteTransfer(planned, "kod");
        } else {
            transferService.cancelTransfer(planned, "vazgeçildi");
        }

        assertStock(row, 10, 2);
    }

    @Test
    @DisplayName("Sevkiyat iadesi de malı deposu düzeltilen satıra koyar")
    void aShipmentReturnGoesToTheCorrectedRow() {
        Product fridge = product("Buzdolabı");
        Stock row = stock(fridge, warehouseA, 10, 0);
        Long receipt = handOver(null, null, warehouseA, fridge, 3).transfer().getId();
        moveTo(row, warehouseB);

        bringBack(receipt, 3);

        assertStock(row, 10, 0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stocks WHERE product_id = ?", Integer.class,
                fridge.getId())).as("yeni satır açılmamalı").isEqualTo(1);
    }

    @Test
    @DisplayName("Emanet depodan çıkarılan satır numarasıyla bulunur, kalan müşterinin satırına dokunulmaz")
    void aConsignedRowIsFoundByItsNumberOnly() {
        jdbc.update("UPDATE warehouses SET warehouse_type = 'EMANET_DEPO' WHERE id = ?", warehouseA.getId());
        Product fridge = product("Buzdolabı");
        Stock row = consigned(fridge, "Fatma Demir", 10);
        Long receipt = handOver(null, null, warehouseA, fridge, 3).transfer().getId();
        Stock other = consigned(fridge, "Mehmet Kaya", 4);
        moveTo(row, warehouseB);

        transferService.deleteTransfer(receipt, "kod");

        assertStock(row, 10, 0);
        assertStock(other, 4, 0);
    }

    @Test
    @DisplayName("Düzeltilen satırdaki iki plan aynı anda kapanınca ikisi de stoktan düşer")
    void simultaneousClosingsOnACorrectedRowBothCount() throws Exception {
        for (int round = 0; round < 5; round++) {
            Product wrong = product("Buzdolabı X");
            Stock row = stock(wrong, warehouseA, 10, 0);
            List<Long> plans = IntStream.range(0, 2)
                    .mapToObj(i -> plan(null, warehouseA, wrong, 3).transfer().getId()).toList();
            correctProduct(row, product("Buzdolabı Y"));

            together(plans.stream().<Runnable>map(id -> () ->
                    transferService.completeScheduledDelivery(id, null, List.of())).toList());

            assertStock(row, 4, 0);
        }
    }

    // ─── Adımlar ─────────────────────────────────────────────────────────────

    private void moveTo(Stock row, Warehouse warehouse) {
        Stock settings = settings();
        settings.setWarehouse(warehouse);
        stockService.updateStock(row.getId(), settings);
    }

    private void correctProduct(Stock row, Product product) {
        Stock settings = settings();
        settings.setProduct(product);
        stockService.updateStock(row.getId(), settings);
    }

    /** Stok Ayarları ekranı gibi: gönderilmeyen alanlara dokunulmaz. */
    private static Stock settings() {
        Stock settings = new Stock();
        settings.setQuantity(null);
        settings.setMinStockLevel(null);
        settings.setReservedQuantity(null);
        settings.setConsignedQuantity(null);
        return settings;
    }

    private void bringBack(Long shipped, int quantity) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT MIN(id) FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, shipped));
        line.setQuantity(quantity);
        TransferReturnRequest request = new TransferReturnRequest();
        // Veritabanı çıkış saatini yukarı yuvarlayabilir; iade çıkıştan önce görünmesin.
        request.setReturnedAt(LocalDateTime.now().plusSeconds(1));
        request.setReason(TransferReturnReason.UNDELIVERED);
        request.setItems(List.of(line));
        transferService.recordReturn(shipped, request);
    }

    private static void together(List<Runnable> jobs) throws Exception {
        SecurityContext admin = SecurityContextHolder.getContext();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(jobs.size());
        try {
            List<Future<Object>> running = jobs.stream().map(job -> pool.submit(() -> {
                SecurityContextHolder.setContext(admin);
                start.await();
                job.run();
                return null;
            })).toList();
            start.countDown();
            for (Future<Object> job : running) job.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private Stock consigned(Product product, String owner, int quantity) {
        Stock row = stock(product, warehouseA, quantity, 0);
        jdbc.update("UPDATE stocks SET customer_name = ? WHERE id = ?", owner, row.getId());
        return row;
    }

    private void assertStock(Stock stock, int quantity, int reserved) {
        assertThat(stockRepository.findById(stock.getId()).orElseThrow())
                .as("stok satırı %s: adet, rezerve", stock.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private int openUnits(Order order) {
        return allocationRepository.findByOrderId(order.getId()).stream()
                .mapToInt(OrderStockAllocation::remaining).sum();
    }
}
