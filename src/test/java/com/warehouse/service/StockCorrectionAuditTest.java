package com.warehouse.service;

import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.enums.TransferType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import static com.warehouse.service.StockImportFile.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Elle yapılan stok düzeltmesi denetim kaydından ayırt edilebilmeli.
 *
 * <p>Elle yazılan fiş sisteme girilene kadar stok çoğu kez elle düzeltiliyor; fiş girilince aynı
 * mal ikinci kez düşüyordu. Fiş ekranı bunu ancak düzeltmeyi mal girişi, sevkiyat ve iadeden
 * ayırabilirse sorabilir; onları da düzeltme saysaydı her fişte boşuna sorardı.</p>
 */
class StockCorrectionAuditTest extends OrderReservationFixture {

    private static final RequestPostProcessor ADMIN = user("ayse").roles("ADMIN");

    @Autowired private MockMvc mockMvc;
    @Autowired private StockImportService importService;

    @MockBean private PhotoStorageService photoStorageService;

    /** Bir stok satırının denetim kaydı. */
    private record Movement(String action, Integer change, Integer oldQuantity, Integer newQuantity,
                            boolean correction, Long productId, Long warehouseId, String username) {}

    /** Üst sınıfın silmesinden önce çalışır; ürün ve depoya bağlı satırlar önden kalkmalı. */
    @AfterEach
    void removeRowsOfThisTest() {
        String warehouses = "(" + warehouseA.getId() + "," + warehouseB.getId() + ")";
        List.of("DELETE FROM audit_logs WHERE entity_type = 'Stock' AND entity_id IN "
                        + "(SELECT id FROM stocks WHERE warehouse_id IN " + warehouses + ")",
                "DELETE FROM stock_requests WHERE stock_id IN "
                        + "(SELECT id FROM stocks WHERE warehouse_id IN " + warehouses + ")",
                "DELETE FROM stock_import_history WHERE warehouse_id IN " + warehouses).forEach(jdbc::execute);
    }

    @Test
    @DisplayName("Stok çıkar: 5 → 3 düzeltme olarak kaydedilir")
    void manualRemovalIsMarkedAsACorrection() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);

        perform(put("/api/admin/stocks/{id}/remove", washer.getId()).param("quantity", "2"), ADMIN);

        assertThat(movements(washer)).containsExactly(correction("STOCK_REMOVE", washer, 5, 3, "ayse"));
    }

    @Test
    @DisplayName("Onaylanan stok çıkarma talebi, stok azaldığı anda düzeltme olarak kaydedilir")
    void anApprovedRemovalRequestIsMarkedAsACorrection() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);

        perform(put("/api/admin/stocks/{id}/remove", washer.getId()).param("quantity", "2"),
                user("cikis").roles("STOCK_OUT"));
        assertThat(movements(washer)).as("talep stoğu değiştirmez").isEmpty();
        approveOnlyRequestFor(washer);

        assertThat(movements(washer)).containsExactly(correction("STOCK_REMOVE", washer, 5, 3, "ayse"));
    }

    @ParameterizedTest(name = "5 → {0}")
    @CsvSource({"9, STOCK_ADD", "3, STOCK_REMOVE"})
    @DisplayName("Excel'in değiştirdiği miktar iki yönde de düzeltmedir")
    void importChangeIsMarkedAsACorrection(int counted, String action) throws IOException {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);

        importQuantity(washer.getProduct(), counted);

        assertThat(movements(washer)).containsExactly(correction(action, washer, 5, counted, "admin"));
    }

    @Test
    @DisplayName("Excel'in açtığı satır da sayım sonucudur: 0 → 4")
    void aRowOpenedByTheImportIsMarkedAsACorrection() throws IOException {
        Product washer = product("Çamaşır Makinesi");

        importQuantity(washer, 4);

        Stock opened = onlyRowOf(washer);
        assertThat(movements(opened)).containsExactly(correction("STOCK_CREATE", opened, 0, 4, "admin"));
    }

    @Test
    @DisplayName("Excel miktarı değiştirmediyse düzeltme yoktur")
    void anImportThatChangesNothingIsNotACorrection() throws IOException {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);
        Product oven = product("Fırın");

        importQuantity(washer.getProduct(), 5);
        importQuantity(oven, 0);

        assertThat(movements(washer)).isEmpty();
        assertThat(movements(onlyRowOf(oven))).singleElement().extracting(Movement::correction).isEqualTo(false);
    }

    @Test
    @DisplayName("Mal girişi, depo çıkışı, iade, silme ve transfer düzeltme değildir")
    void shipmentsAndGoodsInAreNotCorrections() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);

        perform(put("/api/admin/stocks/{id}/add", washer.getId()).param("quantity", "4"), ADMIN);
        perform(put("/api/admin/stocks/{id}/add", washer.getId()).param("quantity", "1"),
                user("giris").roles("STOCK_IN"));
        approveOnlyRequestFor(washer);
        Long returned = handOver(null, null, warehouseA, washer.getProduct(), 2).transfer().getId();
        giveBack(returned, 1);
        Long deleted = handOver(null, null, warehouseA, washer.getProduct(), 3).transfer().getId();
        transferService.deleteTransfer(deleted, "12345");
        moveToWarehouseB(washer.getProduct(), 2);

        // 5 + 4 + 1 − 2 + 1 − 3 + 3 − 2
        assertThat(stockRepository.findById(washer.getId()).orElseThrow().getQuantity()).isEqualTo(7);
        assertThat(movements(washer)).extracting(Movement::change).containsExactly(4, 1, -2, 1, -3, 3, -2);
        assertThat(movements(washer)).allSatisfy(movement -> {
            assertThat(movement.correction()).as("%s", movement).isFalse();
            assertThat(movement.oldQuantity()).as("%s", movement).isNull();
            assertThat(movement.newQuantity()).as("%s", movement).isNull();
        });
    }

    private void perform(MockHttpServletRequestBuilder request, RequestPostProcessor as) throws Exception {
        SecurityContext context = SecurityContextHolder.getContext();
        mockMvc.perform(request.with(as)).andExpect(status().is2xxSuccessful());
        // İstek biterken temizlenir; sonraki doğrudan servis çağrıları kurulumdaki kullanıcıyı kullanır.
        SecurityContextHolder.setContext(context);
    }

    private void approveOnlyRequestFor(Stock row) throws Exception {
        Long requestId = jdbc.queryForObject(
                "SELECT id FROM stock_requests WHERE stock_id = ? AND status = 'PENDING'", Long.class, row.getId());
        perform(post("/api/admin/stock-requests/{id}/approve", requestId), ADMIN);
    }

    private void importQuantity(Product product, int quantity) throws IOException {
        when(photoStorageService.storeDocument(anyString(), any(), any(), any()))
                .thenReturn("imports/" + System.nanoTime());
        assertThat(importService.importStocks(warehouseA.getId(), StockImportFile.of(row(product.getSku(), quantity)))
                .getStatus()).isEqualTo("SUCCESS");
    }

    private void giveBack(Long transferId, int quantity) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT id FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, transferId));
        line.setQuantity(quantity);
        TransferReturnRequest request = new TransferReturnRequest();
        // Aynı saat vuruşunda girilen iade, yuvarlanan çıkış saatinden önce görünebilir.
        request.setReturnedAt(LocalDateTime.now().plusSeconds(1));
        request.setReason(TransferReturnReason.UNDELIVERED);
        request.setItems(List.of(line));
        transferService.recordReturn(transferId, request);
    }

    private void moveToWarehouseB(Product product, int quantity) {
        StockTransfer transfer = new StockTransfer();
        transfer.setTransferType(TransferType.WAREHOUSE);
        transfer.setSourceWarehouse(warehouseA);
        transfer.setDestinationWarehouse(warehouseB);
        transfer.setDriverName("Ahmet Yılmaz");
        transfer.setDriverTcId("12345678901");
        transfer.setDriverPhone("05551234567");
        transfer.setVehiclePlate("51 ATS 303");
        transfer.setTransferDate(LocalDateTime.now());
        StockTransferItem item = new StockTransferItem();
        item.setProduct(product);
        item.setQuantity(quantity);
        transfer.addItem(item);
        Long transferId = transferService.createTransfer(transfer).getId();
        transferService.startTransfer(transferId);
        transferService.completeTransfer(transferId, null);
    }

    private Stock onlyRowOf(Product product) {
        Long id = jdbc.queryForObject("SELECT id FROM stocks WHERE product_id = ? AND warehouse_id = ?",
                Long.class, product.getId(), warehouseA.getId());
        Stock row = stockRepository.findById(id).orElseThrow();
        row.setProduct(product);
        row.setWarehouse(warehouseA);
        return row;
    }

    private static Movement correction(String action, Stock row, int before, int after, String username) {
        return new Movement(action, after - before, before, after, true,
                row.getProduct().getId(), row.getWarehouse().getId(), username);
    }

    /** Satırın miktarını değiştiren kayıtlar; rezerve hareketleri sayılmaz. */
    private List<Movement> movements(Stock row) {
        return jdbc.query("SELECT action, quantity, old_quantity, new_quantity, correction, product_id, warehouse_id, "
                        + "username FROM audit_logs WHERE entity_type = 'Stock' AND entity_id = ? "
                        + "AND action IN ('STOCK_CREATE', 'STOCK_ADD', 'STOCK_REMOVE') ORDER BY id",
                (result, index) -> new Movement(result.getString("action"),
                        result.getObject("quantity", Integer.class),
                        result.getObject("old_quantity", Integer.class),
                        result.getObject("new_quantity", Integer.class),
                        result.getBoolean("correction"),
                        result.getObject("product_id", Long.class),
                        result.getObject("warehouse_id", Long.class),
                        result.getString("username")), row.getId());
    }
}
