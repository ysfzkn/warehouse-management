package com.warehouse.service;

import com.warehouse.assistant.store.dto.StoreProductCard;
import com.warehouse.assistant.store.tools.StoreProductCompareTool;
import com.warehouse.assistant.store.tools.StoreStockCheckTool;
import com.warehouse.dto.store.CartItemDto;
import com.warehouse.entity.BundleItem;
import com.warehouse.entity.Product;
import com.warehouse.entity.ProductType;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockImportHistory;
import com.warehouse.repository.BundleItemRepository;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Eksi stoğu okuyan ve yazan yollar.
 *
 * <p>Depolar arası toplam alınırken bir depodaki eksik öbür deponun malından düşülüyordu; site
 * olan malı satmaz, hatta müşteriye eksi sayı gösterirdi. Yazan tarafta ise eksi yalnızca onaylı
 * çıkışla oluşmalı: düzenleme, yeni kayıt ve Excel eksiği büyütemez.</p>
 */
class NegativeStockRulesTest extends OrderReservationFixture {

    /** Testin kendi sepetleri; temizlikte yalnızca bunlar silinir. */
    private static final String SESSION = "eksi-stok-testi";

    @Autowired private MockMvc mockMvc;
    @Autowired private StockService stockService;
    @Autowired private StockImportService importService;
    @Autowired private ProductService productService;
    @Autowired private CartService cartService;
    @Autowired private CheckoutService checkoutService;
    @Autowired private StockNotificationService stockNotificationService;
    @Autowired private BundleItemRepository bundleItemRepository;

    @MockBean private EmailService emailService;
    @MockBean private PhotoStorageService photoStorageService;

    /** Üst sınıfın silmesinden önce çalışır; ürün ve depoya bağlı satırlar önden kalkmalı. */
    @AfterEach
    void removeRowsOfThisTest() {
        String products = "(SELECT p.id FROM products p JOIN categories c ON c.id = p.category_id "
                + "WHERE c.slug LIKE 'siparis-onerisi-%')";
        List.of("DELETE FROM audit_logs WHERE product_id IN " + products,
                "DELETE FROM stock_import_history WHERE warehouse_id IN ("
                        + warehouseA.getId() + "," + warehouseB.getId() + ")",
                "DELETE FROM stock_notification_subscriptions WHERE product_id IN " + products,
                "DELETE FROM cart_items WHERE product_id IN " + products,
                "DELETE FROM carts WHERE session_id = '" + SESSION + "' OR customer_id = " + ayse.getId(),
                "DELETE FROM bundle_items WHERE product_id IN " + products).forEach(jdbc::execute);
    }

    @Test
    @DisplayName("A deposu −3, B deposu 5 ise site, sepet, ödeme ve asistan 5 der")
    void storefrontSellsOnlyWhatOtherWarehousesHold() throws Exception {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, -3, 0);
        stock(fridge, warehouseB, 5, 0);
        Product set = bundleOf(fridge);

        productPage(fridge).andExpect(jsonPath("$.availableQuantity").value(5));
        productPage(set).andExpect(jsonPath("$.availableQuantity").value(5));
        assertThat(cartLine(fridge).getAvailableStock()).as("sepet").isEqualTo(5);
        assertThat(cartLine(set).getAvailableStock()).as("sepetteki set").isEqualTo(5);
        assertThat(checkoutErrors(fridge, 5)).as("ödeme").isEmpty();
        assertThat(assistantStock(fridge)).as("asistan").isEqualTo(5);
        assertThat(comparisonCard(fridge).totalStock).as("asistan kartı").isEqualTo(5);
    }

    @Test
    @DisplayName("Hiç satılabilir mal yoksa müşteri eksi sayı değil 0 görür")
    void customersNeverSeeANegativeNumber() throws Exception {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, -3, 0);
        stock(fridge, warehouseB, 2, 6);
        Product set = bundleOf(fridge);

        productPage(fridge).andExpect(jsonPath("$.availableQuantity").value(0))
                .andExpect(jsonPath("$.stockStatus").value("OUT_OF_STOCK"));
        productPage(set).andExpect(jsonPath("$.availableQuantity").value(0));
        assertThat(cartLine(fridge).getAvailableStock()).as("sepet").isZero();
        assertThat(cartLine(set).getAvailableStock()).as("sepetteki set").isZero();
        assertThat(checkoutErrors(fridge, 1)).singleElement().asString().endsWith("Mevcut: 0");
        assertThat(assistantStock(fridge)).as("asistan ayrılmış malı da satılık saymaz").isZero();
        assertThat(comparisonCard(fridge).inStock).as("asistan kartı").isFalse();
    }

    @Test
    @DisplayName("Stok bildirimi, eksiği başka depodaki maldan düşmez")
    void backInStockMailLooksAtSellableUnits() {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, -8, 0);
        stockNotificationService.subscribe(fridge.getId(), "musteri@test.com", null);

        assertThat(stockNotificationService.checkAndNotifyProduct(fridge.getId())).isZero();
        verifyNoInteractions(emailService);

        stock(fridge, warehouseB, 5, 0);
        assertThat(stockNotificationService.checkAndNotifyProduct(fridge.getId())).isEqualTo(1);
        verify(emailService).sendBackInStockNotification(eq("musteri@test.com"), eq("Buzdolabı"), any(), any(), any());
    }

    @Test
    @DisplayName("Eksideki satırın notu ve alt sınırı kaydedilir, miktarı değişmez")
    void noteCanBeSavedOnANegativeRow() throws Exception {
        Stock row = stock(product("Buzdolabı"), warehouseA, -3, 1);

        update(row, "{\"quantity\":50,\"consignedQuantity\":0,\"minStockLevel\":4,\"additionNote\":\"Giriş fişi 12 aranıyor\"}")
                .andExpect(status().isOk());

        Stock saved = reload(row);
        assertThat(saved.getAdditionNote()).isEqualTo("Giriş fişi 12 aranıyor");
        assertThat(saved.getMinStockLevel()).isEqualTo(4);
        assertThat(saved.getQuantity()).isEqualTo(-3);
        assertThat(saved.getReservedQuantity()).as("istekte olmayan rezerve değişmez").isEqualTo(1);
    }

    @Test
    @DisplayName("Rezerve ya da emanet artırılarak eksik ne büyütülür ne oluşturulur; azaltılabilir")
    void raisingReservationCannotDeepenTheShortage() throws Exception {
        Stock shortRow = stock(product("Buzdolabı"), warehouseA, 0, 2);
        Stock healthyRow = stock(product("Fırın"), warehouseA, 2, 0);

        update(shortRow, "{\"reservedQuantity\":3}").andExpect(status().isBadRequest());
        update(shortRow, "{\"consignedQuantity\":1}").andExpect(status().isBadRequest());
        update(healthyRow, "{\"reservedQuantity\":3}").andExpect(status().isBadRequest());
        assertThat(reload(shortRow).getAvailableQuantity()).isEqualTo(-2);
        assertThat(reload(healthyRow).getAvailableQuantity()).isEqualTo(2);

        update(shortRow, "{\"reservedQuantity\":1}").andExpect(status().isOk());
        assertThat(reload(shortRow).getAvailableQuantity()).isEqualTo(-1);
    }

    @Test
    @DisplayName("Eksik, satırı başka depoya ya da ürüne taşıyarak oraya aktarılamaz")
    void aShortageCannotBeMovedElsewhere() throws Exception {
        Stock row = stock(product("Buzdolabı"), warehouseA, -3, 0);

        update(row, "{\"warehouse\":{\"id\":" + warehouseB.getId() + "}}").andExpect(status().isBadRequest());
        update(row, "{\"product\":{\"id\":" + product("Fırın").getId() + "}}").andExpect(status().isBadRequest());

        assertThat(stockRepository.findIdsByWarehousesAndProducts(
                List.of(warehouseA.getId()), List.of(row.getProduct().getId()))).containsExactly(row.getId());
    }

    @Test
    @DisplayName("Yeni stok kaydı eksi miktarla açılamaz")
    void aNewRowCannotStartBelowZero() throws Exception {
        Product fridge = product("Buzdolabı");
        String row = "{\"product\":{\"id\":" + fridge.getId() + "},\"warehouse\":{\"id\":" + warehouseA.getId()
                + "},\"quantity\":-4}";

        mockMvc.perform(post("/api/admin/stocks").contentType(MediaType.APPLICATION_JSON).content(row))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/admin/stocks/bulk").contentType(MediaType.APPLICATION_JSON).content("[" + row + "]"))
                .andExpect(status().isBadRequest());

        assertThat(stockService.getStocksByProduct(fridge.getId())).isEmpty();
    }

    @Test
    @DisplayName("Stok ekleme eksiden toplar: −3 + 10 = 7")
    void addingStockCountsUpFromTheNegative() {
        Stock row = stock(product("Buzdolabı"), warehouseA, -3, 0);

        stockService.addToStock(row.getId(), 10);

        assertThat(reload(row).getQuantity()).isEqualTo(7);
    }

    @Test
    @DisplayName("Excel yeni bir eksi miktar yazamaz; satır hata verir ve arkasında kayıt bırakmaz")
    void importRejectsANewNegativeQuantity() throws IOException {
        Stock healthy = stock(product("Buzdolabı"), warehouseA, 5, 0);
        Stock negative = stock(product("Fırın"), warehouseA, -3, 0);

        StockImportHistory history = importRows(
                row(healthy.getProduct().getSku(), -2),
                row(negative.getProduct().getSku(), -4),
                row("YENI-" + System.nanoTime(), -1));

        assertThat(history.getFailedRows()).contains("Miktar eksi olamaz");
        assertThat(history.getStatus()).isEqualTo("FAILED");
        assertThat(history.getCreatedProducts()).as("hatalı satır ürün açmaz").isZero();
        assertThat(reload(healthy).getQuantity()).isEqualTo(5);
        assertThat(reload(negative).getQuantity()).isEqualTo(-3);
    }

    @Test
    @DisplayName("Dışa aktarılan eksi miktar değişmeden geri yüklenebilir")
    void importAcceptsTheUnchangedNegativeQuantity() throws IOException {
        Stock negative = stock(product("Fırın"), warehouseA, -3, 0);

        assertThat(importRows(row(negative.getProduct().getSku(), -3)).getStatus()).isEqualTo("SUCCESS");

        assertThat(reload(negative).getQuantity()).isEqualTo(-3);
        assertThat(movements(negative)).isEmpty();
    }

    @Test
    @DisplayName("Okunamayan miktar stoğu sıfırlamaz")
    void importRejectsAnUnreadableQuantity() throws IOException {
        Stock row = stock(product("Buzdolabı"), warehouseA, 5, 0);
        String sku = row.getProduct().getSku();

        assertThat(importRows(row(sku, "sayılacak"), row(sku, 10.5)).getFailedRows())
                .contains("Miktar okunamadı: sayılacak", "Miktar okunamadı: 10.5");
        assertThat(reload(row).getQuantity()).isEqualTo(5);

        assertThat(importRows(row(sku, "1.250")).getStatus()).as("binlik ayırıcı").isEqualTo("SUCCESS");
        assertThat(reload(row).getQuantity()).isEqualTo(1250);
    }

    @Test
    @DisplayName("Excel'in azalttığı adet hareket kaydına yazılır")
    void importLogsADecrease() throws IOException {
        Stock row = stock(product("Buzdolabı"), warehouseA, 10, 0);

        importRows(row(row.getProduct().getSku(), 4));

        assertThat(reload(row).getQuantity()).isEqualTo(4);
        assertThat(movements(row)).singleElement().satisfies(entry -> {
            assertThat(entry.get("ACTION")).isEqualTo("STOCK_REMOVE");
            assertThat(entry.get("QUANTITY")).isEqualTo(-6);
            assertThat(entry.get("PRODUCT_ID")).isEqualTo(row.getProduct().getId());
            assertThat(entry.get("WAREHOUSE_ID")).isEqualTo(warehouseA.getId());
            assertThat(entry.get("USERNAME")).isEqualTo("admin");
        });
    }

    private Product bundleOf(Product member) {
        Product set = product("Set");
        jdbc.update("UPDATE products SET product_type = ? WHERE id = ?", ProductType.BUNDLE.name(), set.getId());
        BundleItem item = new BundleItem();
        item.setBundle(set);
        item.setProduct(member);
        bundleItemRepository.save(item);
        return set;
    }

    private ResultActions productPage(Product product) throws Exception {
        return mockMvc.perform(get("/api/store/products/{slug}", product.getSlug())).andExpect(status().isOk());
    }

    private CartItemDto cartLine(Product product) {
        return cartService.addItem(null, SESSION, product.getId(), 1).getItems().stream()
                .filter(item -> item.getProductId().equals(product.getId())).findFirst().orElseThrow();
    }

    private List<String> checkoutErrors(Product product, int quantity) {
        cartService.addItem(ayse.getId(), null, product.getId(), quantity);
        return checkoutService.validateCheckout(ayse.getId()).getErrors();
    }

    private long assistantStock(Product product) {
        return new StoreStockCheckTool(productService, stockService).checkStock(product.getId(), null).totalQuantity;
    }

    private StoreProductCard comparisonCard(Product product) {
        return new StoreProductCompareTool(productService, stockService)
                .compareProducts(product.getId(), null).get(0);
    }

    private ResultActions update(Stock row, String body) throws Exception {
        return mockMvc.perform(put("/api/admin/stocks/{id}", row.getId())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Stock reload(Stock row) {
        return stockRepository.findById(row.getId()).orElseThrow();
    }

    private List<Map<String, Object>> movements(Stock row) {
        return jdbc.queryForList("SELECT action, quantity, product_id, warehouse_id, username FROM audit_logs "
                + "WHERE entity_type = 'Stock' AND entity_id = ?", row.getId());
    }

    private static Object[] row(String sku, Object quantity) {
        return new Object[] {"Ürün " + sku, sku, "Sipariş Önerisi", quantity};
    }

    private StockImportHistory importRows(Object[]... rows) throws IOException {
        when(photoStorageService.storeDocument(anyString(), any(), any(), any()))
                .thenReturn("imports/" + System.nanoTime());
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("Ürün Adı");
            for (int i = 0; i < rows.length; i++) {
                Row line = sheet.createRow(i + 1);
                for (int column = 0; column < rows[i].length; column++) {
                    if (rows[i][column] instanceof Number number) {
                        line.createCell(column).setCellValue(number.doubleValue());
                    } else {
                        line.createCell(column).setCellValue(rows[i][column].toString());
                    }
                }
            }
            workbook.write(out);
            return importService.importStocks(warehouseA.getId(),
                    new MockMultipartFile("file", "stok.xlsx", null, out.toByteArray()));
        }
    }
}
