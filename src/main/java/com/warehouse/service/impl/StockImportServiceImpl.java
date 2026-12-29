package com.warehouse.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.warehouse.config.ImportProperties;
import com.warehouse.dto.AuditMetadata;
import com.warehouse.entity.*;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.*;
import com.warehouse.service.AuditService;
import com.warehouse.service.NotificationService;
import com.warehouse.enums.AuditAction;
import com.warehouse.enums.DomainEntityType;
import com.warehouse.service.StockImportService;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.warehouse.constants.ImportMessages;
import com.warehouse.constants.NotificationMessages;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Implementation of StockImportService for managing stock imports from Excel files.
 */
@Service
@Transactional
public class StockImportServiceImpl implements StockImportService {

    private static final Logger logger = LoggerFactory.getLogger(StockImportServiceImpl.class);
    private static final String TEMPLATE_SHEET_NAME = ImportMessages.TEMPLATE_SHEET_NAME;
    /** 1250, 1.250 ya da 1250,00 */
    private static final Pattern WHOLE_QUANTITY = Pattern.compile("[+-]?(\\d+|\\d{1,3}(\\.\\d{3})+)(,0+)?");

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final BrandRepository brandRepository;
    private final WarehouseRepository warehouseRepository;
    private final StockRepository stockRepository;
    private final StockImportHistoryRepository historyRepository;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final ImportProperties importProperties;
    private final com.warehouse.service.PhotoStorageService photoStorageService;

    public StockImportServiceImpl(ProductRepository productRepository,
                                  CategoryRepository categoryRepository,
                                  BrandRepository brandRepository,
                                  WarehouseRepository warehouseRepository,
                                  StockRepository stockRepository,
                                  StockImportHistoryRepository historyRepository,
                                  AuditService auditService,
                                  NotificationService notificationService,
                                  ImportProperties importProperties,
                                  com.warehouse.service.PhotoStorageService photoStorageService) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.brandRepository = brandRepository;
        this.warehouseRepository = warehouseRepository;
        this.stockRepository = stockRepository;
        this.historyRepository = historyRepository;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.importProperties = importProperties;
        this.photoStorageService = photoStorageService;
    }

    @Override
    public XSSFWorkbook generateTemplate() {
        logger.debug("Generating stock import template");
        XSSFWorkbook workbook = new XSSFWorkbook();
        Sheet sheet = workbook.createSheet(TEMPLATE_SHEET_NAME);

        CellStyle headerStyle = createHeaderStyle(workbook);

        Row header = sheet.createRow(0);
        String[] headers = {
            "Ürün Adı (zorunlu)",
            "Stok Kodu (zorunlu)",
            "Kategori Adı (zorunlu)",
            "Miktar (zorunlu)",
            "Marka (opsiyonel)",
            "Emanet (opsiyonel)",
            "Fiyat (opsiyonel)",
            "Minimum Stok (opsiyonel)",
            "Rezerve (opsiyonel)"
        };

        for (int i = 0; i < headers.length; i++) {
            header.createCell(i).setCellValue(headers[i]);
            header.getCell(i).setCellStyle(headerStyle);
        }

        for (int i = 0; i < headers.length; i++) {
            sheet.autoSizeColumn(i);
        }

        logger.debug("Template generated successfully");
        return workbook;
    }

    @Override
    public com.warehouse.entity.StockImportHistory importStocks(Long warehouseId, MultipartFile file) throws IOException {
        logger.info("Starting stock import for warehouse id: {}", warehouseId);
        Warehouse warehouse = warehouseRepository.findById(warehouseId)
                .orElseThrow(() -> {
                    logger.error("Warehouse not found with id: {}", warehouseId);
                    return new IllegalArgumentException("Warehouse not found: " + warehouseId);
                });

        // Back up the original file to storage (S3/MinIO) for audit/redownload.
        // The storage key is persisted as history.storedFilename.
        String storageKey;
        byte[] fileBytes = file.getBytes();
        try (InputStream uploadStream = new java.io.ByteArrayInputStream(fileBytes)) {
            storageKey = photoStorageService.storeDocument(
                    "imports/" + warehouseId,
                    file.getOriginalFilename(),
                    file.getContentType(),
                    uploadStream
            );
        }
        com.warehouse.entity.StockImportHistory history = createImportHistory(file, warehouse, storageKey);

        try {
            // Process the Excel file in-memory (from the uploaded bytes) — no disk path needed.
            ImportResult result = processExcelBytes(fileBytes, warehouse);
            updateHistoryWithResult(history, result);
            logger.info("Stock import completed. Status: {}, Processed: {}/{}, Failed: {}", 
                    history.getStatus(), result.getProcessedRows(), result.getTotalRows(), result.getFailedRows().size());
        } catch (Exception ex) {
            logger.error("Error during stock import for warehouse id: {}", warehouseId, ex);
            history.setStatus(ImportMessages.STATUS_FAILED);
            history.setErrorMessage(ex.getMessage());
            historyRepository.save(history);
            throw ex;
        } finally {
            historyRepository.save(history);
        }

        return history;
    }

    private CellStyle createHeaderStyle(XSSFWorkbook workbook) {
        XSSFFont boldFont = workbook.createFont();
        boldFont.setBold(true);
        CellStyle headerStyle = workbook.createCellStyle();
        headerStyle.setFont(boldFont);
        headerStyle.setAlignment(HorizontalAlignment.CENTER);
        headerStyle.setBorderTop(BorderStyle.THIN);
        headerStyle.setBorderBottom(BorderStyle.THIN);
        headerStyle.setBorderLeft(BorderStyle.THIN);
        headerStyle.setBorderRight(BorderStyle.THIN);
        return headerStyle;
    }

    /**
     * @deprecated {@link com.warehouse.service.PhotoStorageService#storeDocument}
     * is now used instead. This method is kept as a local-only fallback (not to be
     * deleted, so it doesn't break old tests), but is never called in the
     * production code path.
     */
    @Deprecated
    private Path storeFile(MultipartFile file, String storedFilename) throws IOException {
        Path dir = resolveImportDir();
        Files.createDirectories(dir);
        Path target = dir.resolve(storedFilename);
        try (InputStream is = file.getInputStream()) {
            Files.copy(is, target, StandardCopyOption.REPLACE_EXISTING);
        }
        logger.debug("File stored: {}", target);
        return target;
    }

    private Path resolveImportDir() {
        String configuredDir = importProperties.getStorageDir();

        // Highest priority: Railway persistent volume mount
        String railwayVolumePath = System.getenv("RAILWAY_VOLUME_MOUNT_PATH");
        if (railwayVolumePath != null && !railwayVolumePath.trim().isEmpty()) {
            Path railwayPath = Paths.get(railwayVolumePath).resolve("warehouse-imports");
            logger.info("Using Railway volume mount for Excel imports: {} (from RAILWAY_VOLUME_MOUNT_PATH={})",
                    railwayPath.toAbsolutePath(), railwayVolumePath);
            return railwayPath.toAbsolutePath();
        }

        // Next priority: Custom IMPORT_STORAGE_DIR env variable
        String customImportDir = System.getenv("IMPORT_STORAGE_DIR");
        if (customImportDir != null && !customImportDir.trim().isEmpty()) {
            Path customPath = Paths.get(customImportDir);
            logger.info("Using custom import storage directory from IMPORT_STORAGE_DIR: {}",
                    customPath.toAbsolutePath());
            return customPath.toAbsolutePath();
        }

        Path basePath = Paths.get(configuredDir);
        if (basePath.isAbsolute()) {
            logger.debug("Using absolute import directory: {}", basePath);
            return basePath;
        }

        Path resolved = Paths.get(System.getProperty("user.dir", ".")).resolve(basePath).toAbsolutePath();
        logger.info("Resolved relative import directory: {} -> {}", configuredDir, resolved);
        return resolved;
    }

    private com.warehouse.entity.StockImportHistory createImportHistory(MultipartFile file, Warehouse warehouse, String storedFilename) {
        com.warehouse.entity.StockImportHistory history = new com.warehouse.entity.StockImportHistory();
        history.setOriginalFilename(file.getOriginalFilename());
        history.setStoredFilename(storedFilename);
        history.setContentType(file.getContentType() != null ? 
                file.getContentType() : ImportMessages.CONTENT_TYPE_XLSX);
        history.setWarehouse(warehouse);
        history.setStatus(ImportMessages.STATUS_PROCESSING);
        return historyRepository.save(history);
    }

    /**
     * Reads the Excel file from an in-memory byte array. No disk I/O → ideal for S3/MinIO.
     */
    private ImportResult processExcelBytes(byte[] bytes, Warehouse warehouse) throws IOException {
        try (InputStream is = new java.io.ByteArrayInputStream(bytes)) {
            return processExcelStream(is, warehouse);
        }
    }

    private ImportResult processExcelStream(InputStream is, Warehouse warehouse) throws IOException {
        ImportResult result = new ImportResult();
        ObjectMapper objectMapper = new ObjectMapper();

        try (XSSFWorkbook workbook = new XSSFWorkbook(is)) {

            Sheet sheet = workbook.getSheetAt(0);
            logger.debug("Processing Excel file with {} rows", sheet.getLastRowNum());

            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;

                int excelRowNumber = i + 1;
                RowData rowData = extractRowData(row, excelRowNumber);

                if (isRowEmpty(rowData)) {
                    continue;
                }

                result.incrementTotalRows();

                try {
                    if (hasMissingRequiredFields(rowData)) {
                        String reason = buildMissingFieldsReason(rowData);
                        result.addFailedRow(new com.warehouse.dto.FailedRowInfo(excelRowNumber, 
                                rowData.getName(), rowData.getSku(), reason));
                        continue;
                    }

                    processRow(rowData, warehouse, result);

                } catch (Exception ex) {
                    logger.warn("Error processing row {}: {}", excelRowNumber, ex.getMessage());
                    String errorMsg = ex.getMessage() != null && !ex.getMessage().isEmpty() 
                            ? ex.getMessage() : ex.getClass().getSimpleName();
                    result.addFailedRow(new com.warehouse.dto.FailedRowInfo(excelRowNumber, 
                            rowData.getName(), rowData.getSku(), ImportMessages.ERROR_PREFIX + errorMsg));
                }
            }

            result.setFailedRowsJson(objectMapper.writeValueAsString(result.getFailedRows()));
        }

        return result;
    }

    private RowData extractRowData(Row row, int rowNumber) {
        return new RowData(
            rowNumber,
            getStringValue(row, 0),  // Product name
            getStringValue(row, 1),  // SKU
            getStringValue(row, 2),  // Category name
            getStringValue(row, 4),  // Brand (optional)
            getNumberText(row, 3),   // Quantity
            getNumberText(row, 5),   // Consigned
            getNumberText(row, 6),   // Price
            getNumberText(row, 7),   // Minimum stock
            getNumberText(row, 8)    // Reserved
        );
    }

    /**
     * Sayı hücresinin ondalığı virgülle yazılır. Metin hücresinde nokta binlik ayırıcıdır; ikisi
     * aynı biçimde gelseydi 1,125 yazan sayı hücresi 1125 okunurdu.
     */
    private String getNumberText(Row row, int index) {
        String text = getStringValue(row, index);
        boolean numeric = text != null
                && row.getCell(index).getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC;
        return numeric ? text.replace('.', ',') : text;
    }

    private String getStringValue(Row row, int index) {
        if (row.getCell(index) == null) return null;
        org.apache.poi.ss.usermodel.Cell cell = row.getCell(index);
        org.apache.poi.ss.usermodel.CellType cellType = cell.getCellType();
        
        if (cellType == org.apache.poi.ss.usermodel.CellType.STRING) {
            return cell.getStringCellValue();
        } else if (cellType == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
            double numericValue = cell.getNumericCellValue();
            if (numericValue == Math.floor(numericValue)) {
                return String.valueOf((long) numericValue);
            }
            return String.valueOf(numericValue);
        } else if (cellType == org.apache.poi.ss.usermodel.CellType.BOOLEAN) {
            return String.valueOf(cell.getBooleanCellValue());
        } else {
            org.apache.poi.ss.usermodel.DataFormatter formatter = new org.apache.poi.ss.usermodel.DataFormatter();
            return formatter.formatCellValue(cell);
        }
    }

    private boolean isRowEmpty(RowData rowData) {
        return isBlank(rowData.getName()) && isBlank(rowData.getSku()) 
                && isBlank(rowData.getCategoryName()) && isBlank(rowData.getQuantity());
    }

    private boolean hasMissingRequiredFields(RowData rowData) {
        return isBlank(rowData.getName()) || isBlank(rowData.getSku()) 
                || isBlank(rowData.getCategoryName()) || isBlank(rowData.getQuantity());
    }

    private String buildMissingFieldsReason(RowData rowData) {
        List<String> missingFields = new ArrayList<>();
        if (isBlank(rowData.getName())) missingFields.add("Ürün Adı");
        if (isBlank(rowData.getSku())) missingFields.add("Stok Kodu");
        if (isBlank(rowData.getCategoryName())) missingFields.add("Kategori Adı");
        if (isBlank(rowData.getQuantity())) missingFields.add("Miktar");
        return ImportMessages.MISSING_REQUIRED_PREFIX + String.join(", ", missingFields);
    }

    private void processRow(RowData rowData, Warehouse warehouse, ImportResult result) {
        BigDecimal price = parsePrice(rowData.getPrice());
        int quantity = parseQuantity(rowData.getQuantity());
        // Ürün ve kategori açılmadan önce: hatalı satır arkasında kayıt bırakmasın.
        rejectNewNegative(rowData.getSku(), warehouse, quantity);
        int minStock = parseIntSafe(rowData.getMinStock(), 0);
        int reserved = parseIntSafe(rowData.getReserved(), 0);
        int consigned = parseIntSafe(rowData.getConsigned(), 0);

        Category category = findOrCreateCategory(rowData.getCategoryName(), result);
        Brand brand = null;
        if (!isBlank(rowData.getBrandName())) {
            brand = findOrCreateBrand(rowData.getBrandName(), result);
        }
        Product product = findOrCreateProduct(rowData, price, category, brand, result);
        findOrUpdateStock(product, warehouse, quantity, minStock, reserved, consigned, result);

        result.incrementProcessedRows();
    }

    /**
     * Miktar stoğun yerine geçer; okunamayan değeri 0 ya da başka bir sayı saymak stoğu sessizce
     * bozardı. Nokta yalnızca binlik ayırıcıdır.
     */
    private static int parseQuantity(String raw) {
        String value = raw.trim();
        try {
            if (WHOLE_QUANTITY.matcher(value).matches()) {
                return Integer.parseInt(value.replaceFirst(",0+$", "").replace(".", ""));
            }
        } catch (NumberFormatException ex) {
            logger.debug("Quantity out of range: {}", value);
        }
        throw new WarehouseManagementException(ErrorCode.INVALID_VALUE,
                ImportMessages.UNREADABLE_QUANTITY_PREFIX + value);
    }

    /** Excel eksik oluşturamaz; dışa aktarılan eksi miktar değişmeden geri yüklenebilir. */
    private void rejectNewNegative(String sku, Warehouse warehouse, int quantity) {
        if (quantity >= 0) {
            return;
        }
        boolean unchanged = productRepository.findBySku(sku.trim())
                .flatMap(product -> stockRepository.findByProductAndWarehouse(product, warehouse))
                .filter(stock -> stock.getQuantity() == quantity)
                .isPresent();
        if (!unchanged) {
            throw new WarehouseManagementException(ErrorCode.INVALID_VALUE, ImportMessages.NEGATIVE_QUANTITY);
        }
    }

    private BigDecimal parsePrice(String priceStr) {
        if (isBlank(priceStr)) {
            return null;
        }
        try {
            BigDecimal price = new BigDecimal(priceStr.trim().replace(",", "."));
            return price.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : price;
        } catch (Exception ex) {
            logger.debug("Failed to parse price: {}", priceStr);
            return null;
        }
    }

    private Category findOrCreateCategory(String categoryName, ImportResult result) {
        return categoryRepository.findByName(categoryName.trim())
                .orElseGet(() -> {
                    Category category = new Category();
                    category.setName(categoryName.trim());
                    category.setSlug(categoryName.trim().toLowerCase()
                        .replace(" ", "-").replaceAll("[^a-z0-9\\-]", "") + "-" + System.currentTimeMillis() % 10000);
                    category.setActive(true);
                    Category saved = categoryRepository.save(category);
                    result.incrementCreatedCategories();
                    logger.debug("Created new category: {}", categoryName);
                    return saved;
                });
    }

    private Brand findOrCreateBrand(String brandName, ImportResult result) {
        return brandRepository.findByName(brandName.trim())
                .orElseGet(() -> {
                    Brand brand = new Brand();
                    brand.setName(brandName.trim());
                    brand.setSlug(brandName.trim().toLowerCase()
                        .replace(" ", "-").replaceAll("[^a-z0-9\\-]", "") + "-" + System.currentTimeMillis() % 10000);
                    brand.setActive(true);
                    Brand saved = brandRepository.save(brand);
                    result.incrementCreatedBrands();
                    logger.debug("Created new brand: {}", brandName);
                    return saved;
                });
    }

    private Product findOrCreateProduct(RowData rowData, BigDecimal price, Category category, Brand brand, ImportResult result) {
        String skuTrimmed = rowData.getSku().trim();
        Optional<Product> existingProduct = productRepository.findBySku(skuTrimmed);
        
        if (existingProduct.isPresent()) {
            Product product = existingProduct.get();
            // If a brand is specified and the product has no brand or a different one, update the brand
            if (brand != null && (product.getBrand() == null || !product.getBrand().getId().equals(brand.getId()))) {
                product.setBrand(brand);
                product.setUpdatedAt(LocalDateTime.now());
                productRepository.save(product);
                logger.debug("Updated product brand: {} -> {}", product.getName(), brand.getName());
            }
            return product;
        }

        Product product = new Product();
        product.setName(com.warehouse.util.TurkishText.toProductNameCase(rowData.getName()));
        product.setSku(skuTrimmed);
        product.setSlug(skuTrimmed.toLowerCase()
            .replace(" ", "-").replaceAll("[^a-z0-9\\-]", ""));
        product.setPrice(price);
        product.setCategory(category);
        product.setBrand(brand);
        product.setActive(true);
        product.setCreatedAt(LocalDateTime.now());
        product.setUpdatedAt(LocalDateTime.now());
        Product saved = productRepository.save(product);
        result.incrementCreatedProducts();
        logger.debug("Created new product: {}", saved.getName());
        return saved;
    }

    private void findOrUpdateStock(Product product, Warehouse warehouse, int quantity, 
                                    int minStock, int reserved, int consigned, ImportResult result) {
        Optional<Stock> existingStock = stockRepository.findByProductAndWarehouse(product, warehouse);
        
        if (existingStock.isPresent()) {
            Stock stock = existingStock.get();
            int oldQty = stock.getQuantity() != null ? stock.getQuantity() : 0;
            stock.setQuantity(quantity);
            stock.setMinStockLevel(minStock);
            stock.setReservedQuantity(reserved);
            stock.setConsignedQuantity(consigned);
            stock.setLastUpdated(LocalDateTime.now());
            stockRepository.save(stock);
            result.incrementUpdatedStocks();

            int delta = quantity - oldQty;
            if (delta > 0) {
                String username = getCurrentUsername();
                // Audit: stock increase
                auditService.log(
                        AuditAction.STOCK_ADD,
                        DomainEntityType.Stock.name(),
                        stock.getId(),
                        username,
                        String.format("Stok artırıldı: Depo=%s, Ürün=%s, Artış=%d, Yeni Miktar=%d",
                                warehouse.getName(), product.getName(), delta, quantity),
                        countedMetadata(stock, oldQty)
                );
                // Notification
                notificationService.create(
                        com.warehouse.constants.NotificationMessages.STOCK_INCREASED_TITLE,
                        String.format("Kullanıcı %s, %s/%s için %d adet stok artırdı.",
                                username, warehouse.getName(), product.getName(), delta),
                        DomainEntityType.Stock.name(),
                        stock.getId()
                );
            } else if (delta < 0) {
                logDecrease(stock, oldQty);
            }
        } else {
            Stock stock = new Stock();
            stock.setProduct(product);
            stock.setWarehouse(warehouse);
            stock.setQuantity(quantity);
            stock.setMinStockLevel(minStock);
            stock.setReservedQuantity(reserved);
            stock.setConsignedQuantity(consigned);
            stock.setLastUpdated(LocalDateTime.now());
            // Sürüm alanı dolu geldiği için kayıt birleştirilir; numara yalnızca dönen satırdadır.
            stock = stockRepository.save(stock);
            result.incrementCreatedStocks();

            String username = getCurrentUsername();
            // Audit: stock creation
            auditService.log(
                    AuditAction.STOCK_CREATE,
                    DomainEntityType.Stock.name(),
                    stock.getId(),
                    username,
                    String.format("Stok oluşturuldu: Depo=%s, Ürün=%s, Miktar=%d",
                            warehouse.getName(), product.getName(), quantity),
                    countedMetadata(stock, 0)
            );
            // Notification
            notificationService.create(
                    com.warehouse.constants.NotificationMessages.STOCK_CREATED_TITLE,
                    String.format("Kullanıcı %s, %s/%s için %d adet stok oluşturdu.",
                            username, warehouse.getName(), product.getName(), quantity),
                    DomainEntityType.Stock.name(),
                    stock.getId()
            );
        }
    }

    private void logDecrease(Stock stock, int oldQuantity) {
        int removed = oldQuantity - stock.getQuantity();
        Product product = stock.getProduct();
        Warehouse warehouse = stock.getWarehouse();
        String username = getCurrentUsername();
        auditService.log(AuditAction.STOCK_REMOVE, DomainEntityType.Stock.name(), stock.getId(), username,
                String.format("Stok azaltıldı: Depo=%s, Ürün=%s, Azalış=%d, Yeni Miktar=%d",
                        warehouse.getName(), product.getName(), removed, stock.getQuantity()),
                countedMetadata(stock, oldQuantity));
        notificationService.create(NotificationMessages.STOCK_DECREASED_TITLE,
                String.format("Kullanıcı %s, %s/%s için %d adet stok azalttı.",
                        username, warehouse.getName(), product.getName(), removed),
                DomainEntityType.Stock.name(), stock.getId());
    }

    /**
     * Excel miktarı sayım sonucudur; değiştirdiği miktar, açtığı satır dahil, elle düzeltmedir.
     *
     * @param oldQuantity yüklemeden önceki adet; satır yoktuysa 0
     */
    private static AuditMetadata countedMetadata(Stock stock, int oldQuantity) {
        Product product = stock.getProduct();
        Warehouse warehouse = stock.getWarehouse();
        int newQuantity = stock.getQuantity();
        return AuditMetadata.builder()
                .warehouseId(warehouse.getId())
                .warehouseName(warehouse.getName())
                .productId(product.getId())
                .productName(product.getName())
                .productSku(product.getSku())
                .quantity(newQuantity - oldQuantity)
                .oldQuantity(oldQuantity)
                .newQuantity(newQuantity)
                .correction(newQuantity != oldQuantity)
                .build();
    }

    private void updateHistoryWithResult(com.warehouse.entity.StockImportHistory history, ImportResult result) {
        history.setTotalRows(result.getTotalRows());
        history.setCreatedProducts(result.getCreatedProducts());
        history.setUpdatedProducts(0);
        history.setCreatedStocks(result.getCreatedStocks());
        history.setUpdatedStocks(result.getUpdatedStocks());
        history.setCreatedCategories(result.getCreatedCategories());

        if (result.getProcessedRows() == 0) {
            history.setStatus(ImportMessages.STATUS_FAILED);
            history.setErrorMessage(ImportMessages.NO_ROWS_PROCESSED);
        } else if (result.getProcessedRows() < result.getTotalRows()) {
            history.setStatus(ImportMessages.STATUS_PARTIAL);
            history.setErrorMessage(String.format(ImportMessages.SKIPPED_ROWS_TEMPLATE, 
                    result.getTotalRows() - result.getProcessedRows()));
        } else {
            history.setStatus(ImportMessages.STATUS_SUCCESS);
        }

        if (!result.getFailedRows().isEmpty()) {
            history.setFailedRows(result.getFailedRowsJson());
        }
    }

    private String sanitizeFilename(String filename) {
        if (filename == null) return "file.xlsx";
        return filename.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private int parseIntSafe(String s, int defaultValue) {
        try {
            if (s == null) return defaultValue;
            String cleaned = s.trim().replace(".", "").replace(",", ".");
            return (int) Math.round(Double.parseDouble(cleaned));
        } catch (Exception ex) {
            logger.debug("Failed to parse integer: {}", s);
            return defaultValue;
        }
    }

    private String getCurrentUsername() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getName() != null) {
                return auth.getName();
            }
        } catch (Exception ignored) {}
        return "system";
    }

    private static class RowData {
        private final String name;
        private final String sku;
        private final String categoryName;
        private final String brandName;
        private final String quantity;
        private final String consigned;
        private final String price;
        private final String minStock;
        private final String reserved;

        RowData(int rowNumber, String name, String sku, String categoryName, String brandName, String quantity,
                String consigned, String price, String minStock, String reserved) {
            this.name = name;
            this.sku = sku;
            this.categoryName = categoryName;
            this.brandName = brandName;
            this.quantity = quantity;
            this.consigned = consigned;
            this.price = price;
            this.minStock = minStock;
            this.reserved = reserved;
        }
        String getName() { return name; }
        String getSku() { return sku; }
        String getCategoryName() { return categoryName; }
        String getBrandName() { return brandName; }
        String getQuantity() { return quantity; }
        String getConsigned() { return consigned; }
        String getPrice() { return price; }
        String getMinStock() { return minStock; }
        String getReserved() { return reserved; }
    }

    private static class ImportResult {
        private int totalRows = 0;
        private int processedRows = 0;
        private int createdProducts = 0;
        private int createdCategories = 0;
        private int createdBrands = 0;
        private int createdStocks = 0;
        private int updatedStocks = 0;
        private final List<com.warehouse.dto.FailedRowInfo> failedRows = new ArrayList<>();
        private String failedRowsJson;

        void incrementTotalRows() { totalRows++; }
        void incrementProcessedRows() { processedRows++; }
        void incrementCreatedProducts() { createdProducts++; }
        void incrementCreatedCategories() { createdCategories++; }
        void incrementCreatedBrands() { createdBrands++; }
        void incrementCreatedStocks() { createdStocks++; }
        void incrementUpdatedStocks() { updatedStocks++; }
        void addFailedRow(com.warehouse.dto.FailedRowInfo row) { failedRows.add(row); }

        int getTotalRows() { return totalRows; }
        int getProcessedRows() { return processedRows; }
        int getCreatedProducts() { return createdProducts; }
        int getCreatedCategories() { return createdCategories; }
        int getCreatedBrands() { return createdBrands; }
        int getCreatedStocks() { return createdStocks; }
        int getUpdatedStocks() { return updatedStocks; }
        List<com.warehouse.dto.FailedRowInfo> getFailedRows() { return failedRows; }
        String getFailedRowsJson() { return failedRowsJson; }
        void setFailedRowsJson(String json) { this.failedRowsJson = json; }
    }
}

