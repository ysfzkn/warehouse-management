package com.warehouse.repository;

import com.warehouse.entity.Stock;
import com.warehouse.entity.Product;
import com.warehouse.entity.Warehouse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.warehouse.enums.WarehouseType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface StockRepository extends JpaRepository<Stock, Long> {

    @Override
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findAll();

    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    Optional<Stock> findByProductAndWarehouse(Product product, Warehouse warehouse);

    @Query("SELECT s FROM Stock s WHERE s.product = :product AND s.warehouse = :warehouse AND (:customerName IS NULL OR s.customerName = :customerName)")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    Optional<Stock> findByProductAndWarehouseAndCustomerName(@Param("product") Product product, 
                                                               @Param("warehouse") Warehouse warehouse,
                                                               @Param("customerName") String customerName);

    @Query("SELECT s FROM Stock s WHERE s.product = :product ORDER BY s.warehouse.name")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findByProduct(@Param("product") Product product);

    /**
     * Batch — total <strong>sellable</strong> quantity for multiple products in a single query:
     * the sum of {@link Stock#sellableQuantity()} over the rows, so a shortage in one warehouse
     * does not hide goods that another warehouse holds.
     * Prevents N+1 (store product list). Returned Object[]: [productId, totalAvailable (Long)].
     */
    @Query("SELECT s.product.id, " +
           "SUM(GREATEST(COALESCE(s.quantity,0) - COALESCE(s.reservedQuantity,0) - COALESCE(s.consignedQuantity,0), 0)) " +
           "FROM Stock s WHERE s.product.id IN :productIds GROUP BY s.product.id")
    List<Object[]> sumAvailableByProductIds(@Param("productIds") List<Long> productIds);

    /**
     * Stock of one warehouse, with everything that can still be shipped first.
     *
     * <p>The product pickers on the transfer, depot-exit and stock screens all read this list
     * and the operator scans it by eye. Rows with nothing left are not selectable, so leaving
     * them mixed in alphabetically means scrolling past dead entries to reach a usable one.
     * The CASE only splits the list in two; the name keeps each half browsable.</p>
     *
     * <p>Availability is deliberately {@code quantity - reserved}, matching what the picker
     * prints in its "Kalan" column. Any other formula here and a row could read "Kalan 3"
     * while sitting in the out-of-stock half.</p>
     *
     * <p>Ordering belongs here rather than in a caller: the database is already reading and
     * sorting these rows, and doing it again in the JVM would be the same work twice. Callers
     * must not re-sort — see the note in WarehouseStockPicker for why that would make rows
     * jump under the operator's cursor.</p>
     */
    @Query("""
        SELECT s FROM Stock s
         WHERE s.warehouse = :warehouse
         ORDER BY CASE WHEN COALESCE(s.quantity, 0) - COALESCE(s.reservedQuantity, 0) > 0
                       THEN 0 ELSE 1 END,
                  s.product.name
    """)
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findByWarehouse(@Param("warehouse") Warehouse warehouse);

    @Query("SELECT s FROM Stock s WHERE s.quantity > 0 AND s.quantity <= (CASE WHEN s.minStockLevel IS NULL OR s.minStockLevel = 0 THEN 2 ELSE s.minStockLevel END)")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findLowStockItems();

    @Query(value = "SELECT COUNT(*) FROM stocks WHERE quantity > 0 AND quantity <= CASE WHEN min_stock_level IS NULL OR min_stock_level = 0 THEN 2 ELSE min_stock_level END", nativeQuery = true)
    long countLowStockItems();

    @Query("SELECT s FROM Stock s WHERE s.quantity <= 0")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findOutOfStockItems();

    @Query("SELECT COUNT(s) FROM Stock s WHERE s.quantity <= 0")
    long countOutOfStockItems();

    /** Rezerve ve emanete ayrılanı rafta karşılanmayan satırlar; eksi stok boş raf sayılır. */
    @Query("SELECT s FROM Stock s WHERE COALESCE(s.reservedQuantity, 0) + COALESCE(s.consignedQuantity, 0) "
        + "> GREATEST(s.quantity, 0)")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findPromisedBeyondShelf();

    /** Kaydı 0'ın altındaki satırlar, en büyük eksik önce. */
    @Query("SELECT s FROM Stock s WHERE s.quantity < 0 ORDER BY s.quantity, s.id")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    Page<Stock> findBelowZero(Pageable pageable);

    @Query("SELECT s FROM Stock s WHERE s.warehouse = :warehouse AND s.quantity <= (CASE WHEN s.minStockLevel IS NULL OR s.minStockLevel = 0 THEN 2 ELSE s.minStockLevel END)")
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findLowStockItemsByWarehouse(@Param("warehouse") Warehouse warehouse);

    @Query("SELECT SUM(GREATEST(s.quantity, 0)) FROM Stock s WHERE s.product = :product")
    Long getTotalQuantityByProduct(@Param("product") Product product);

    @Query("SELECT SUM(GREATEST(s.quantity, 0)) FROM Stock s WHERE s.warehouse = :warehouse")
    Long getTotalQuantityByWarehouse(@Param("warehouse") Warehouse warehouse);

    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    @Query("""
        SELECT s FROM Stock s
        JOIN s.product p
        JOIN p.category c
        LEFT JOIN c.parent cp
        WHERE (:brandId IS NULL OR p.brand.id = :brandId)
          AND (:colorId IS NULL OR p.color.id = :colorId)
          AND (:warehouseId IS NULL OR s.warehouse.id = :warehouseId)
          AND (COALESCE(:hasWarehouseFilter, false) = false OR s.warehouse.id IN :warehouseIds)
          AND (
                :categoryId IS NULL
                OR c.id = :categoryId
                OR (cp IS NOT NULL AND cp.id = :categoryId)
          )
          AND (:subCategoryId IS NULL OR c.id = :subCategoryId)
          AND (:searchEnabled = false OR (
                LOWER(p.name) LIKE :searchPattern
             OR LOWER(p.sku) LIKE :searchPattern
             OR LOWER(s.warehouse.name) LIKE :searchPattern
             OR LOWER(COALESCE(s.warehouse.location, '')) LIKE :searchPattern
             OR LOWER(COALESCE(s.additionNote, '')) LIKE :searchPattern
             OR LOWER(COALESCE(s.customerName, '')) LIKE :searchPattern
             OR LOWER(COALESCE(s.customerPhone, '')) LIKE :searchPattern
             OR COALESCE(s.customerSearch, '') LIKE :customerSearchPattern
             OR COALESCE(s.irsaliyeKey, '') LIKE :irsaliyeSearchPattern))
          AND (:irsaliyeKeyPattern IS NULL OR COALESCE(s.irsaliyeKey, '') LIKE :irsaliyeKeyPattern)
          AND (CAST(:irsaliyeDateFrom AS date) IS NULL OR s.irsaliyeDate >= :irsaliyeDateFrom)
          AND (CAST(:irsaliyeDateTo AS date) IS NULL OR s.irsaliyeDate <= :irsaliyeDateTo)
          AND (:reservedOnly = false OR COALESCE(s.reservedQuantity, 0) > 0)
          AND (:consignedOnly = false OR COALESCE(s.consignedQuantity, 0) > 0)
          AND (:hideOutOfStock = false OR s.quantity <> 0)
          AND (
                :status = 'ALL'
                OR (:status = 'LOW' AND s.quantity > 0 AND s.quantity <= (CASE WHEN s.minStockLevel IS NULL OR s.minStockLevel = 0 THEN 2 ELSE s.minStockLevel END))
                OR (:status = 'OUT' AND s.quantity <= 0)
          )
          AND s.lastUpdated >= :lastUpdatedFrom
          AND s.lastUpdated <= :lastUpdatedTo
    """)
    Page<Stock> findByFilters(@Param("brandId") Long brandId,
                              @Param("colorId") Long colorId,
                              @Param("warehouseId") Long warehouseId,
                              @Param("warehouseIds") java.util.List<Long> warehouseIds,
                              @Param("hasWarehouseFilter") Boolean hasWarehouseFilter,
                              @Param("categoryId") Long categoryId,
                              @Param("subCategoryId") Long subCategoryId,
                              @Param("searchEnabled") boolean searchEnabled,
                              @Param("searchPattern") String searchPattern,
                              @Param("customerSearchPattern") String customerSearchPattern,
                              @Param("irsaliyeSearchPattern") String irsaliyeSearchPattern,
                              @Param("irsaliyeKeyPattern") String irsaliyeKeyPattern,
                              @Param("irsaliyeDateFrom") java.time.LocalDate irsaliyeDateFrom,
                              @Param("irsaliyeDateTo") java.time.LocalDate irsaliyeDateTo,
                              @Param("reservedOnly") boolean reservedOnly,
                              @Param("consignedOnly") boolean consignedOnly,
                              @Param("hideOutOfStock") boolean hideOutOfStock,
                              @Param("status") String status,
                              @Param("lastUpdatedFrom") java.time.LocalDateTime lastUpdatedFrom,
                              @Param("lastUpdatedTo") java.time.LocalDateTime lastUpdatedTo,
                              Pageable pageable);

    @Query("""
        SELECT COALESCE(SUM(GREATEST(s.quantity, 0)), 0) FROM Stock s
        JOIN s.product p
        JOIN p.category c
        LEFT JOIN c.parent cp
        WHERE (:brandId IS NULL OR p.brand.id = :brandId)
          AND (:colorId IS NULL OR p.color.id = :colorId)
          AND (:warehouseId IS NULL OR s.warehouse.id = :warehouseId)
          AND (COALESCE(:hasWarehouseFilter, false) = false OR s.warehouse.id IN :warehouseIds)
          AND (
                :categoryId IS NULL
                OR c.id = :categoryId
                OR (cp IS NOT NULL AND cp.id = :categoryId)
          )
          AND (:subCategoryId IS NULL OR c.id = :subCategoryId)
          AND (:searchEnabled = false OR (
                LOWER(p.name) LIKE :searchPattern
             OR LOWER(p.sku) LIKE :searchPattern
             OR LOWER(s.warehouse.name) LIKE :searchPattern
             OR LOWER(COALESCE(s.warehouse.location, '')) LIKE :searchPattern
             OR LOWER(COALESCE(s.additionNote, '')) LIKE :searchPattern
             OR LOWER(COALESCE(s.customerName, '')) LIKE :searchPattern
             OR LOWER(COALESCE(s.customerPhone, '')) LIKE :searchPattern
             OR COALESCE(s.customerSearch, '') LIKE :customerSearchPattern
             OR COALESCE(s.irsaliyeKey, '') LIKE :irsaliyeSearchPattern))
          AND (:irsaliyeKeyPattern IS NULL OR COALESCE(s.irsaliyeKey, '') LIKE :irsaliyeKeyPattern)
          AND (CAST(:irsaliyeDateFrom AS date) IS NULL OR s.irsaliyeDate >= :irsaliyeDateFrom)
          AND (CAST(:irsaliyeDateTo AS date) IS NULL OR s.irsaliyeDate <= :irsaliyeDateTo)
          AND (:reservedOnly = false OR COALESCE(s.reservedQuantity, 0) > 0)
          AND (:consignedOnly = false OR COALESCE(s.consignedQuantity, 0) > 0)
          AND (:hideOutOfStock = false OR s.quantity <> 0)
          AND (
                :status = 'ALL'
                OR (:status = 'LOW' AND s.quantity > 0 AND s.quantity <= (CASE WHEN s.minStockLevel IS NULL OR s.minStockLevel = 0 THEN 2 ELSE s.minStockLevel END))
                OR (:status = 'OUT' AND s.quantity <= 0)
          )
          AND s.lastUpdated >= :lastUpdatedFrom
          AND s.lastUpdated <= :lastUpdatedTo
    """)
    Long sumQuantityByFilters(@Param("brandId") Long brandId,
                              @Param("colorId") Long colorId,
                              @Param("warehouseId") Long warehouseId,
                              @Param("warehouseIds") java.util.List<Long> warehouseIds,
                              @Param("hasWarehouseFilter") Boolean hasWarehouseFilter,
                              @Param("categoryId") Long categoryId,
                              @Param("subCategoryId") Long subCategoryId,
                              @Param("searchEnabled") boolean searchEnabled,
                              @Param("searchPattern") String searchPattern,
                              @Param("customerSearchPattern") String customerSearchPattern,
                              @Param("irsaliyeSearchPattern") String irsaliyeSearchPattern,
                              @Param("irsaliyeKeyPattern") String irsaliyeKeyPattern,
                              @Param("irsaliyeDateFrom") java.time.LocalDate irsaliyeDateFrom,
                              @Param("irsaliyeDateTo") java.time.LocalDate irsaliyeDateTo,
                              @Param("reservedOnly") boolean reservedOnly,
                              @Param("consignedOnly") boolean consignedOnly,
                              @Param("hideOutOfStock") boolean hideOutOfStock,
                              @Param("status") String status,
                              @Param("lastUpdatedFrom") java.time.LocalDateTime lastUpdatedFrom,
                              @Param("lastUpdatedTo") java.time.LocalDateTime lastUpdatedTo);

    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    @Query("""
        SELECT s FROM Stock s
        JOIN FETCH s.warehouse w
        JOIN FETCH s.product p
        WHERE (
              w.warehouseType = :warehouseType
              OR LOWER(w.name) LIKE '%emanet%'
        )
          AND (:warehouseId IS NULL OR w.id = :warehouseId)
          AND (:searchEnabled = false OR (
                TRIM(COALESCE(s.customerName, '')) LIKE :searchPatternRaw
             OR LOWER(TRIM(COALESCE(s.customerName, ''))) LIKE :searchPatternLower
             OR TRIM(COALESCE(s.customerPhone, '')) LIKE :searchPatternRaw
             OR LOWER(TRIM(COALESCE(s.customerPhone, ''))) LIKE :searchPatternLower
             OR (
                  :digitsEnabled = true AND
                  REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(COALESCE(s.customerPhone, ''), ' ', ''), '-', ''), '+', ''), '(', ''), ')', '') LIKE :digitsPattern
             )
          ))
        ORDER BY s.lastUpdated DESC
    """)
    Page<Stock> findEmanetByCustomer(@Param("warehouseType") WarehouseType warehouseType,
                                     @Param("warehouseId") Long warehouseId,
                                     @Param("searchEnabled") boolean searchEnabled,
                                     @Param("searchPatternRaw") String searchPatternRaw,
                                     @Param("searchPatternLower") String searchPatternLower,
                                     @Param("digitsEnabled") boolean digitsEnabled,
                                     @Param("digitsPattern") String digitsPattern,
                                     Pageable pageable);

    @Query("""
        SELECT DISTINCT
          TRIM(COALESCE(s.customerName, '')) AS customerName,
          TRIM(COALESCE(s.customerPhone, '')) AS customerPhone
        FROM Stock s
        JOIN s.warehouse w
        WHERE (
              w.warehouseType = :warehouseType
              OR LOWER(w.name) LIKE '%emanet%'
        )
          AND (:warehouseId IS NULL OR w.id = :warehouseId)
          AND (COALESCE(s.customerName, '') <> '' OR COALESCE(s.customerPhone, '') <> '')
          AND (:searchEnabled = false OR (
                TRIM(COALESCE(s.customerName, '')) LIKE :searchPatternRaw
             OR LOWER(TRIM(COALESCE(s.customerName, ''))) LIKE :searchPatternLower
             OR TRIM(COALESCE(s.customerPhone, '')) LIKE :searchPatternRaw
             OR LOWER(TRIM(COALESCE(s.customerPhone, ''))) LIKE :searchPatternLower
             OR (
                  :digitsEnabled = true AND
                  REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(COALESCE(s.customerPhone, ''), ' ', ''), '-', ''), '+', ''), '(', ''), ')', '') LIKE :digitsPattern
             )
          ))
        ORDER BY
          TRIM(COALESCE(s.customerName, '')) ASC,
          TRIM(COALESCE(s.customerPhone, '')) ASC
    """)
    List<EmanetCustomerCandidate> findEmanetCustomerCandidates(@Param("warehouseType") WarehouseType warehouseType,
                                                               @Param("warehouseId") Long warehouseId,
                                                               @Param("searchEnabled") boolean searchEnabled,
                                                               @Param("searchPatternRaw") String searchPatternRaw,
                                                               @Param("searchPatternLower") String searchPatternLower,
                                                               @Param("digitsEnabled") boolean digitsEnabled,
                                                               @Param("digitsPattern") String digitsPattern,
                                                               Pageable pageable);

    interface EmanetCustomerCandidate {
        String getCustomerName();
        String getCustomerPhone();
    }

    @Query("""
        SELECT COALESCE(SUM(GREATEST(s.quantity, 0)), 0) FROM Stock s
        JOIN s.warehouse w
        WHERE (
              w.warehouseType = :warehouseType
              OR LOWER(w.name) LIKE '%emanet%'
        )
          AND (:warehouseId IS NULL OR w.id = :warehouseId)
          AND (:searchEnabled = false OR (
                TRIM(COALESCE(s.customerName, '')) LIKE :searchPatternRaw
             OR LOWER(TRIM(COALESCE(s.customerName, ''))) LIKE :searchPatternLower
             OR TRIM(COALESCE(s.customerPhone, '')) LIKE :searchPatternRaw
             OR LOWER(TRIM(COALESCE(s.customerPhone, ''))) LIKE :searchPatternLower
             OR (
                  :digitsEnabled = true AND
                  REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(COALESCE(s.customerPhone, ''), ' ', ''), '-', ''), '+', ''), '(', ''), ')', '') LIKE :digitsPattern
             )
          ))
    """)
    Long sumEmanetDepotQuantity(@Param("warehouseType") WarehouseType warehouseType,
                               @Param("warehouseId") Long warehouseId,
                               @Param("searchEnabled") boolean searchEnabled,
                               @Param("searchPatternRaw") String searchPatternRaw,
                               @Param("searchPatternLower") String searchPatternLower,
                               @Param("digitsEnabled") boolean digitsEnabled,
                               @Param("digitsPattern") String digitsPattern);

    @Query("""
        SELECT COALESCE(SUM(GREATEST(s.quantity, 0)), 0) FROM Stock s
        JOIN s.warehouse w
        JOIN s.product p
        WHERE p.id = :productId
          AND (
              w.warehouseType = :warehouseType
              OR LOWER(w.name) LIKE '%emanet%'
          )
          AND (:warehouseId IS NULL OR w.id = :warehouseId)
    """)
    Long sumEmanetDepotQuantityByProduct(@Param("warehouseType") WarehouseType warehouseType,
                                         @Param("warehouseId") Long warehouseId,
                                         @Param("productId") Long productId);

    @Query("""
        SELECT COALESCE(SUM(GREATEST(
          COALESCE(s.quantity, 0)
          - COALESCE(s.reservedQuantity, 0)
          - COALESCE(s.consignedQuantity, 0), 0)
        ), 0) FROM Stock s
        JOIN s.warehouse w
        JOIN s.product p
        WHERE p.id = :productId
          AND (
              w.warehouseType = :warehouseType
              OR LOWER(w.name) LIKE '%emanet%'
          )
          AND (:warehouseId IS NULL OR w.id = :warehouseId)
    """)
    Long sumEmanetDepotAvailableByProduct(@Param("warehouseType") WarehouseType warehouseType,
                                          @Param("warehouseId") Long warehouseId,
                                          @Param("productId") Long productId);

    @Query("""
        SELECT s FROM Stock s
        WHERE s.warehouse = :warehouse
          AND s.product.id IN :productIds
    """)
    @EntityGraph(value = Stock.GRAPH_WITH_PRODUCT_AND_WAREHOUSE, type = EntityGraph.EntityGraphType.LOAD)
    List<Stock> findByWarehouseAndProductIds(@Param("warehouse") Warehouse warehouse,
                                             @Param("productIds") Collection<Long> productIds);

    @Query("""
        SELECT s.product.id AS productId, SUM(GREATEST(s.quantity, 0)) AS totalQuantity
        FROM Stock s
        WHERE s.product.id IN :productIds
        GROUP BY s.product.id
    """)
    List<ProductQuantityAggregate> getTotalQuantitiesByProductIds(@Param("productIds") Collection<Long> productIds);

    interface ProductQuantityAggregate {
        Long getProductId();
        Long getTotalQuantity();
    }

    @Query("""
        SELECT s.warehouse.id AS warehouseId, COALESCE(SUM(GREATEST(s.quantity, 0)), 0) AS totalQuantity
        FROM Stock s
        WHERE s.warehouse.id IN :warehouseIds
        GROUP BY s.warehouse.id
    """)
    List<WarehouseQuantityAggregate> getTotalQuantitiesByWarehouseIds(@Param("warehouseIds") Collection<Long> warehouseIds);

    interface WarehouseQuantityAggregate {
        Long getWarehouseId();
        Long getTotalQuantity();
    }

    // ============================================================================
    // Dashboard Optimized Queries
    // ============================================================================

    /**
     * Get aggregated stock statistics for dashboard.
     * Returns: totalStockQuantity, totalReserved, totalConsigned, totalStockValue
     */
    @Query(value = """
        SELECT 
            COALESCE(SUM(GREATEST(s.quantity, 0)), 0) as totalQuantity,
            COALESCE(SUM(s.reserved_quantity), 0) as totalReserved,
            COALESCE(SUM(s.consigned_quantity), 0) as totalConsigned,
            COALESCE(SUM(GREATEST(s.quantity, 0) * p.price), 0) as totalValue
        FROM stocks s
        INNER JOIN products p ON s.product_id = p.id
        """, nativeQuery = true)
    StockAggregateResult getStockAggregates();

    interface StockAggregateResult {
        Long getTotalQuantity();
        Long getTotalReserved();
        Long getTotalConsigned();
        java.math.BigDecimal getTotalValue();
    }

    /**
     * Get warehouse-level aggregated statistics for dashboard.
     */
    @Query(value = """
        SELECT 
            w.id as warehouseId,
            w.name as warehouseName,
            w.location as warehouseLocation,
            COALESCE(SUM(GREATEST(s.quantity, 0)), 0) as totalQuantity,
            COALESCE(SUM(s.reserved_quantity), 0) as reserved,
            COALESCE(SUM(s.consigned_quantity), 0) as consigned,
            COUNT(DISTINCT s.product_id) as productCount,
            COALESCE(SUM(GREATEST(s.quantity, 0) * p.price), 0) as totalValue
        FROM warehouses w
        LEFT JOIN stocks s ON w.id = s.warehouse_id
        LEFT JOIN products p ON s.product_id = p.id
        GROUP BY w.id, w.name, w.location
        ORDER BY w.name
        """, nativeQuery = true)
    List<WarehouseStatsResult> getWarehouseStats();

    interface WarehouseStatsResult {
        Long getWarehouseId();
        String getWarehouseName();
        String getWarehouseLocation();
        Long getTotalQuantity();
        Long getReserved();
        Long getConsigned();
        Long getProductCount();
        java.math.BigDecimal getTotalValue();
    }

    /**
     * Get low stock items with minimal data for dashboard display.
     * Only returns first 50 items for performance.
     */
    @Query(value = """
        SELECT 
            s.id as stockId,
            p.id as productId,
            p.name as productName,
            p.sku as productSku,
            w.id as warehouseId,
            w.name as warehouseName,
            s.quantity as quantity,
            s.min_stock_level as minStockLevel,
            p.brand_id as brandId,
            p.color_id as colorId
        FROM stocks s
        INNER JOIN products p ON s.product_id = p.id
        INNER JOIN warehouses w ON s.warehouse_id = w.id
        WHERE s.quantity > 0 
          AND s.quantity <= CASE 
              WHEN s.min_stock_level IS NULL OR s.min_stock_level = 0 THEN 2 
              ELSE s.min_stock_level 
          END
        ORDER BY s.quantity ASC, p.name ASC
        LIMIT 50
        """, nativeQuery = true)
    List<LowStockItemResult> getLowStockItemsForDashboard();

    interface LowStockItemResult {
        Long getStockId();
        Long getProductId();
        String getProductName();
        String getProductSku();
        Long getWarehouseId();
        String getWarehouseName();
        Integer getQuantity();
        Integer getMinStockLevel();
        Long getBrandId();
        Long getColorId();
    }

    /**
     * Get out of stock items with minimal data for dashboard display.
     * Only returns first 50 items for performance.
     */
    @Query(value = """
        SELECT 
            s.id as stockId,
            p.id as productId,
            p.name as productName,
            p.sku as productSku,
            w.id as warehouseId,
            w.name as warehouseName,
            s.quantity as quantity,
            p.brand_id as brandId,
            p.color_id as colorId
        FROM stocks s
        INNER JOIN products p ON s.product_id = p.id
        INNER JOIN warehouses w ON s.warehouse_id = w.id
        WHERE s.quantity <= 0
        ORDER BY p.name ASC
        LIMIT 50
        """, nativeQuery = true)
    List<OutOfStockItemResult> getOutOfStockItemsForDashboard();

    interface OutOfStockItemResult {
        Long getStockId();
        Long getProductId();
        String getProductName();
        String getProductSku();
        Long getWarehouseId();
        String getWarehouseName();
        Integer getQuantity();
        Long getBrandId();
        Long getColorId();
    }

    /**
     * Get aggregated stock statistics with filters for dashboard.
     * Note: warehouseIds should be null if no warehouse filter is applied.
     */
    @Query(value = """
        SELECT 
            COALESCE(SUM(GREATEST(s.quantity, 0)), 0) as totalQuantity,
            COALESCE(SUM(s.reserved_quantity), 0) as totalReserved,
            COALESCE(SUM(s.consigned_quantity), 0) as totalConsigned,
            COALESCE(SUM(GREATEST(s.quantity, 0) * p.price), 0) as totalValue,
            COUNT(DISTINCT p.id) as productCount
        FROM stocks s
        INNER JOIN products p ON s.product_id = p.id
        WHERE (:brandId IS NULL OR p.brand_id = :brandId)
          AND (:colorId IS NULL OR p.color_id = :colorId)
          AND (COALESCE(:hasWarehouseFilter, false) = false OR s.warehouse_id IN (:warehouseIds))
        """, nativeQuery = true)
    FilteredStockAggregateResult getFilteredStockAggregates(
            @Param("brandId") Long brandId,
            @Param("colorId") Long colorId,
            @Param("warehouseIds") java.util.List<Long> warehouseIds,
            @Param("hasWarehouseFilter") Boolean hasWarehouseFilter);

    interface FilteredStockAggregateResult {
        Long getTotalQuantity();
        Long getTotalReserved();
        Long getTotalConsigned();
        java.math.BigDecimal getTotalValue();
        Long getProductCount();
    }

    /**
     * Count low stock items with filters.
     */
    @Query(value = """
        SELECT COUNT(*) 
        FROM stocks s
        INNER JOIN products p ON s.product_id = p.id
        WHERE s.quantity > 0 
          AND s.quantity <= CASE WHEN s.min_stock_level IS NULL OR s.min_stock_level = 0 THEN 2 ELSE s.min_stock_level END
          AND (:brandId IS NULL OR p.brand_id = :brandId)
          AND (:colorId IS NULL OR p.color_id = :colorId)
          AND (COALESCE(:hasWarehouseFilter, false) = false OR s.warehouse_id IN (:warehouseIds))
        """, nativeQuery = true)
    long countFilteredLowStockItems(
            @Param("brandId") Long brandId,
            @Param("colorId") Long colorId,
            @Param("warehouseIds") java.util.List<Long> warehouseIds,
            @Param("hasWarehouseFilter") Boolean hasWarehouseFilter);

    /**
     * Count out of stock items with filters.
     */
    @Query(value = """
        SELECT COUNT(*) 
        FROM stocks s
        INNER JOIN products p ON s.product_id = p.id
        WHERE s.quantity <= 0
          AND (:brandId IS NULL OR p.brand_id = :brandId)
          AND (:colorId IS NULL OR p.color_id = :colorId)
          AND (COALESCE(:hasWarehouseFilter, false) = false OR s.warehouse_id IN (:warehouseIds))
        """, nativeQuery = true)
    long countFilteredOutOfStockItems(
            @Param("brandId") Long brandId,
            @Param("colorId") Long colorId,
            @Param("warehouseIds") java.util.List<Long> warehouseIds,
            @Param("hasWarehouseFilter") Boolean hasWarehouseFilter);

    // ============================================================================
    // Checkout: Pessimistic locking for stock reservation
    // ============================================================================

    @Query(value = "SELECT * FROM stocks WHERE product_id = :productId " +
        "AND (quantity - COALESCE(reserved_quantity, 0) - COALESCE(consigned_quantity, 0)) > 0 " +
        "ORDER BY (quantity - COALESCE(reserved_quantity, 0) - COALESCE(consigned_quantity, 0)) DESC " +
        "FOR UPDATE", nativeQuery = true)
    List<Stock> findAvailableByProductForUpdate(@Param("productId") Long productId);

    /** Hep numara sırasıyla kilitler; aynı satırlara dokunan iki sipariş birbirini kilitleyemez. */
    @Query(value = "SELECT * FROM stocks WHERE id IN (:stockIds) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Stock> findAllByIdForUpdate(@Param("stockIds") java.util.Collection<Long> stockIds);

    /** Ürünlerin bütün stok satırları; {@link #findAllByIdForUpdate} ile aynı kilit sırası. */
    @Query(value = "SELECT * FROM stocks WHERE product_id IN (:productIds) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Stock> findAllByProductForUpdate(@Param("productIds") java.util.Collection<Long> productIds);

    /** Yalnızca numaralar: satır, kilitlenmeden önce eski hâliyle belleğe alınmasın. */
    @Query("SELECT s.id FROM Stock s WHERE s.warehouse.id IN :warehouseIds AND s.product.id IN :productIds")
    List<Long> findIdsByWarehousesAndProducts(@Param("warehouseIds") java.util.Collection<Long> warehouseIds,
                                              @Param("productIds") java.util.Collection<Long> productIds);

    /**
     * Ürünün bu depoda satırı yoksa 0 adetle açar. Aynı ürün için aynı anda kesilen iki makbuzdan
     * ikincisi birincinin bitmesini bekler ve onun açtığı satırı kullanır; varlık üzerinden
     * kaydedilseydi benzersizlik hatasıyla düşerdi.
     */
    @Modifying
    @Query(value = "INSERT INTO stocks (product_id, warehouse_id, quantity, min_stock_level, reserved_quantity, " +
        "consigned_quantity, last_updated, version) " +
        "SELECT p.id, w.id, 0, 0, 0, 0, CURRENT_TIMESTAMP, 0 FROM products p, warehouses w " +
        "WHERE p.id = :productId AND w.id = :warehouseId AND NOT EXISTS " +
        "(SELECT 1 FROM stocks s WHERE s.product_id = p.id AND s.warehouse_id = w.id) " +
        "ON CONFLICT DO NOTHING", nativeQuery = true)
    void openRowIfMissing(@Param("productId") Long productId, @Param("warehouseId") Long warehouseId);

    // ============================================================================
    // İrsaliye: one delivery, many stock rows
    // ============================================================================

    /**
     * What a waybill number adds up to. One irsaliye covers a whole truckload, so the useful
     * question at entry time is not "does this number exist" but "how much is already on it" —
     * that is what tells the operator they are adding to the right delivery.
     */
    interface IrsaliyeSummary {
        String getIrsaliyeNo();
        java.time.LocalDate getIrsaliyeDate();
        long getStockCount();
        long getTotalQuantity();
        java.time.LocalDateTime getLastUpdated();
    }

    /**
     * Groups stock rows by the folded waybill key, so a delivery entered as "ABC 2026-14" one day
     * and "abc202614" the next still adds up to one entry.
     *
     * <p>The displayed number is a {@code MAX} over the group. Every member normalises to the same
     * key, so they differ only in punctuation and case — any of them reads correctly, and picking
     * one deterministically beats showing the same delivery twice.</p>
     */
    @Query("""
        SELECT MAX(s.irsaliyeNo) AS irsaliyeNo,
               MAX(s.irsaliyeDate) AS irsaliyeDate,
               COUNT(s) AS stockCount,
               COALESCE(SUM(GREATEST(s.quantity, 0)), 0) AS totalQuantity,
               MAX(s.lastUpdated) AS lastUpdated
          FROM Stock s
         WHERE s.irsaliyeKey IS NOT NULL
           AND (:pattern IS NULL OR s.irsaliyeKey LIKE :pattern)
         GROUP BY s.irsaliyeKey
         ORDER BY MAX(s.lastUpdated) DESC
    """)
    List<IrsaliyeSummary> summarizeIrsaliye(@Param("pattern") String pattern, Pageable pageable);
}
