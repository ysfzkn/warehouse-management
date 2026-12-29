package com.warehouse.repository;

import com.warehouse.entity.Category;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.WarehouseType;
import com.warehouse.repository.StockRepository.FilteredStockAggregateResult;
import com.warehouse.repository.StockRepository.StockAggregateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stok eksiye düşebildiğinde liste, sayaç ve toplam sorguları.
 *
 * <p>Sorgular stoğun en az 0 olduğunu varsayıyordu: "biten" yalnızca tam 0'a bakıyor, toplamlar
 * eksi satırı olduğu gibi ekliyordu. Böyle kalsaydı eksideki ürün hiçbir listede görünmez, bir
 * üründeki eksik de başka ürünün malını gizlerdi.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class NegativeStockQueryTest {

    private static final BigDecimal PRICE = new BigDecimal("100.00");
    private static final Pageable BY_NAME = PageRequest.of(0, 50, Sort.by("name"));

    @Autowired private StockRepository stockRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private CategoryRepository categoryRepository;

    private Category category;
    private Warehouse warehouseA;
    private Warehouse warehouseB;

    @BeforeEach
    void setUp() {
        category = new Category();
        category.setName("Eksi Stok");
        category.setSlug("eksi-stok-" + System.nanoTime());
        category = categoryRepository.save(category);
        warehouseA = warehouse("Depo A", WarehouseType.STANDART);
        warehouseB = warehouse("Depo B", WarehouseType.STANDART);
    }

    @Test
    @DisplayName("Biten: 0 ve altı; liste, sayaç ve özet aynı satırları sayar")
    void negativeRowCountsAsOutOfStock() {
        long countBefore = stockRepository.countOutOfStockItems();
        Stock negative = stock(product("Eksi"), warehouseA, -3, 0);
        Stock empty = stock(product("Sıfır"), warehouseA, 0, 0);
        Stock full = stock(product("Dolu"), warehouseA, 9, 0);

        assertThat(filtered("OUT", false)).containsExactlyInAnyOrder(negative.getId(), empty.getId());
        assertThat(filtered("LOW", false)).isEmpty();
        assertThat(stockRepository.findOutOfStockItems()).extracting(Stock::getId)
                .contains(negative.getId(), empty.getId()).doesNotContain(full.getId());
        assertThat(stockRepository.getOutOfStockItemsForDashboard())
                .extracting(StockRepository.OutOfStockItemResult::getStockId)
                .contains(negative.getId(), empty.getId()).doesNotContain(full.getId());
        assertThat(stockRepository.countOutOfStockItems() - countBefore).as("genel sayaç").isEqualTo(2);
        assertThat(stockRepository.countFilteredOutOfStockItems(null, null, List.of(warehouseA.getId()), true))
                .as("süzülmüş sayaç").isEqualTo(2);
        assertThat(negative.isOutOfStock()).isTrue();
        assertThat(full.isOutOfStock()).isFalse();
    }

    @Test
    @DisplayName("Biteni gizle yalnızca tam 0 olanı gizler; eksideki kontrol edilmeden kaybolmaz")
    void hidingFinishedItemsKeepsNegativeRows() {
        Stock negative = stock(product("Eksi"), warehouseA, -3, 0);
        stock(product("Sıfır"), warehouseA, 0, 0);
        Stock full = stock(product("Dolu"), warehouseA, 9, 0);

        assertThat(filtered("ALL", true)).containsExactlyInAnyOrder(negative.getId(), full.getId());
    }

    @Test
    @DisplayName("Toplam adet ve değerde eksi satır 0 sayılır")
    void totalsTreatNegativeRowsAsZero() {
        StockAggregateResult before = stockRepository.getStockAggregates();
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, -3, 0);
        stock(fridge, warehouseB, 5, 0);
        List<Long> warehouses = List.of(warehouseA.getId(), warehouseB.getId());

        assertThat(stockRepository.getTotalQuantityByProduct(fridge)).as("ürün toplamı").isEqualTo(5);
        assertThat(stockRepository.getTotalQuantitiesByProductIds(List.of(fridge.getId())))
                .extracting(StockRepository.ProductQuantityAggregate::getTotalQuantity).containsExactly(5L);
        assertThat(stockRepository.getTotalQuantityByWarehouse(warehouseA)).as("depo toplamı").isZero();
        assertThat(stockRepository.getTotalQuantitiesByWarehouseIds(warehouses))
                .extracting(StockRepository.WarehouseQuantityAggregate::getTotalQuantity)
                .containsExactlyInAnyOrder(0L, 5L);
        assertThat(sumFiltered()).as("süzülmüş toplam").isEqualTo(5);

        StockAggregateResult after = stockRepository.getStockAggregates();
        assertThat(after.getTotalQuantity() - before.getTotalQuantity()).as("özet adedi").isEqualTo(5);
        assertThat(after.getTotalValue().subtract(before.getTotalValue())).as("özet değeri")
                .isEqualByComparingTo("500");
        FilteredStockAggregateResult filtered =
                stockRepository.getFilteredStockAggregates(null, null, warehouses, true);
        assertThat(filtered.getTotalQuantity()).as("süzülmüş özet adedi").isEqualTo(5);
        assertThat(filtered.getTotalValue()).as("süzülmüş özet değeri").isEqualByComparingTo("500");
        assertThat(stockRepository.getWarehouseStats())
                .filteredOn(row -> row.getWarehouseId().equals(warehouseA.getId()))
                .singleElement().satisfies(row -> {
                    assertThat(row.getTotalQuantity()).as("depo özeti adedi").isZero();
                    assertThat(row.getTotalValue()).as("depo özeti değeri").isEqualByComparingTo("0");
                });
    }

    @Test
    @DisplayName("İrsaliye özetinde eksi satır başka ürünün adedini azaltmaz")
    void aWaybillSummaryTreatsNegativeRowsAsZero() {
        String waybill = "EKSI" + System.nanoTime();
        stockOnWaybill(product("Eksi"), -3, waybill);
        stockOnWaybill(product("Dolu"), 5, waybill);

        assertThat(stockRepository.summarizeIrsaliye("%" + waybill + "%", PageRequest.of(0, 5)))
                .singleElement().satisfies(row -> {
                    assertThat(row.getTotalQuantity()).isEqualTo(5);
                    assertThat(row.getStockCount()).isEqualTo(2);
                });
    }

    @Test
    @DisplayName("Emanet toplamları ve kullanılabilir toplamı da eksi satırı 0 sayar")
    void consignmentTotalsTreatNegativeRowsAsZero() {
        Warehouse consignment = warehouse("Emanet", WarehouseType.EMANET_DEPO);
        Product fridge = product("Buzdolabı");
        stock(fridge, consignment, -3, 0);
        stock(fridge, consignment, 1, 4);
        stock(fridge, consignment, 5, 1);

        assertThat(stockRepository.sumEmanetDepotQuantityByProduct(
                WarehouseType.EMANET_DEPO, consignment.getId(), fridge.getId())).isEqualTo(6);
        assertThat(stockRepository.sumEmanetDepotQuantity(
                WarehouseType.EMANET_DEPO, consignment.getId(), false, "%", "%", false, "%")).isEqualTo(6);
        assertThat(stockRepository.sumEmanetDepotAvailableByProduct(
                WarehouseType.EMANET_DEPO, consignment.getId(), fridge.getId())).isEqualTo(4);
    }

    @Test
    @DisplayName("Satılabilir toplam, depoların yalnızca artı kullanılabilirlerini toplar")
    void sellableTotalAddsOnlyPositiveRows() {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, 2, 8);
        stock(fridge, warehouseB, 5, 1);
        Product oven = product("Fırın");
        stock(oven, warehouseA, -3, 0);

        assertThat(sellable(fridge)).isEqualTo(4);
        assertThat(sellable(oven)).isZero();
    }

    @Test
    @DisplayName("Bir depoda eksik olan ama başka depoda bulunan ürün sitede tükenenlerin önünde durur")
    void theStorefrontSortsByWhatCanBeSold() {
        Product soldOut = product("A tükenmiş");
        Product sellable = product("Z satılabilir");
        stock(soldOut, warehouseA, 0, 0);
        stock(sellable, warehouseA, -8, 0);
        stock(sellable, warehouseB, 5, 0);

        assertThat(productRepository.findActiveByFilters(null, category.getId(), null, null, null, BY_NAME))
                .extracting(Product::getName).containsExactly("Z satılabilir", "A tükenmiş");
        assertThat(productRepository.findActiveByMultiFilters(null, category.getId(), null, null, BY_NAME))
                .extracting(Product::getName).containsExactly("Z satılabilir", "A tükenmiş");
    }

    private long sellable(Product product) {
        Object[] row = stockRepository.sumAvailableByProductIds(List.of(product.getId())).get(0);
        return ((Number) row[1]).longValue();
    }

    private List<Long> filtered(String status, boolean hideOutOfStock) {
        return stockRepository.findByFilters(null, null, warehouseA.getId(), List.of(0L), false, null, null,
                        false, "%", "%", "%", null, null, null, false, false, hideOutOfStock, status,
                        LocalDateTime.of(1970, 1, 1, 0, 0), LocalDateTime.of(2099, 1, 1, 0, 0), PageRequest.of(0, 50))
                .map(Stock::getId).getContent();
    }

    private Long sumFiltered() {
        return stockRepository.sumQuantityByFilters(null, null, null, List.of(0L), false, category.getId(), null,
                false, "%", "%", "%", null, null, null, false, false, false, "ALL",
                LocalDateTime.of(1970, 1, 1, 0, 0), LocalDateTime.of(2099, 1, 1, 0, 0));
    }

    private Stock stock(Product product, Warehouse warehouse, int quantity, int reserved) {
        Stock stock = new Stock(product, warehouse, quantity);
        stock.setReservedQuantity(reserved);
        return stockRepository.saveAndFlush(stock);
    }

    private void stockOnWaybill(Product product, int quantity, String waybill) {
        Stock stock = new Stock(product, warehouseA, quantity);
        stock.setIrsaliyeNo(waybill);
        stockRepository.saveAndFlush(stock);
    }

    private Product product(String name) {
        Product product = new Product();
        product.setName(name);
        product.setSku("EKSI-" + System.nanoTime());
        product.setSlug("eksi-" + System.nanoTime());
        product.setCategory(category);
        product.setPrice(PRICE);
        product.setActive(true);
        return productRepository.save(product);
    }

    private Warehouse warehouse(String name, WarehouseType type) {
        Warehouse warehouse = new Warehouse();
        warehouse.setName(name + " " + System.nanoTime());
        warehouse.setLocation("Niğde");
        warehouse.setWarehouseType(type);
        return warehouseRepository.save(warehouse);
    }
}
