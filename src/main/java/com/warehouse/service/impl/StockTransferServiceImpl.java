package com.warehouse.service.impl;

import com.warehouse.constants.BusinessMessages;
import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.AuditMetadata;
import com.warehouse.dto.BulkDeleteResponse;
import com.warehouse.dto.CarrierAssignmentRequest;
import com.warehouse.dto.DeliveryReceiptDto;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.NotificationRequest;
import com.warehouse.dto.SlipCorrectionDto;
import com.warehouse.event.ScheduledDeliveryPlannedEvent;
import com.warehouse.dto.StockTransferFilter;
import com.warehouse.dto.StockTransferSummary;
import com.warehouse.dto.StockTransferDeletionResult;
import com.warehouse.dto.TransferReturnDto;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.enums.TransferReturnOrderOutcome;
import com.warehouse.entity.Order;
import com.warehouse.entity.Product;
import com.warehouse.entity.ProductType;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.entity.TransferReturn;
import com.warehouse.entity.TransferReturnItem;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.AuditAction;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.ShortagePolicy;
import com.warehouse.enums.SlipStockDecision;
import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferType;
import com.warehouse.enums.TransferApprovalStatus;
import com.warehouse.enums.WarehouseType;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.StockTransferRepository;
import com.warehouse.repository.TransferReturnRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.WarehouseRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.service.AuditService;
import com.warehouse.service.HandoverShortageCalculator.Demand;
import com.warehouse.service.LinkedOrderProgressService;
import com.warehouse.service.LinkedOrderProgressService.ShipmentStage;
import com.warehouse.service.NotificationService;
import com.warehouse.service.OrderAllocationService;
import com.warehouse.service.OrderLinkSuggestionService;
import com.warehouse.service.PaperSlipService;
import com.warehouse.service.ReceiptShortages;
import com.warehouse.service.ReturnStockRows;
import com.warehouse.service.ShortageApproval;
import com.warehouse.service.ShortageNotice;
import com.warehouse.service.StockTransferService;
import com.warehouse.service.StockService;
import com.warehouse.service.AdminSecurityService;
import com.warehouse.util.CurrentUser;
import com.warehouse.util.EntityValidator;
import com.warehouse.util.TurkishText;
import com.warehouse.util.ValidationUtil;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.warehouse.constants.NotificationMessages;
import com.warehouse.enums.DomainEntityType;
import com.warehouse.enums.RoleName;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;


/**
 * Implementation of StockTransferService for managing stock transfers.
 */
@Service
@Transactional
public class StockTransferServiceImpl implements StockTransferService {

    private static final Logger logger = LoggerFactory.getLogger(StockTransferServiceImpl.class);

    /**
     * Planlı teslimat sayacının durum sayaçları haritasındaki anahtarı.
     *
     * <p>Gerçek bir {@link TransferStatus} değil — planlı sevkiyat PENDING ya da IN_TRANSIT
     * olabiliyor ve ikisinden de düşülüp buraya toplanıyor. Enum'a yeni bir değer eklemek
     * yerine sayaç düzeyinde ayrılmasının sebebi, tamamlama ve iptal yollarının mevcut
     * durumları zaten doğru işlemesi: yeni bir durum, o yolların hepsini yeniden gözden
     * geçirmeyi gerektirirdi.</p>
     */
    private static final String SCHEDULED_COUNT_KEY = "SCHEDULED";

    /** Siparişin geçmişinde, teslimini bekleten sevkiyat kalktığında görünen neden. */
    private static final String SHIPMENT_REMOVED_NOTE = "Bekleyen başka sevkiyat kalmadı";

    /** Planlı teslimat tarihinin bildirim ve denetim metinlerindeki biçimi. */
    private static final DateTimeFormatter SCHEDULED_DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    /**
     * Depo çıkış makbuzunun bağlanabildiği sipariş durumları. Teslim edilmiş sipariş yalnızca
     * ayrılmış malı duruyorsa bağlanır: geri dönen mal yeniden ayrılır ama durum değişmez.
     */
    private static final Set<OrderStatus> LINKABLE_TO_HANDOVER = EnumSet.of(
            OrderStatus.PAID, OrderStatus.PREPARING, OrderStatus.SHIPPED, OrderStatus.DELIVERED);

    private final StockTransferRepository stockTransferRepository;
    private final TransferReturnRepository transferReturnRepository;
    private final com.warehouse.repository.ReturnRequestRepository returnRequestRepository;
    private final StockRepository stockRepository;
    private final ProductRepository productRepository;
    private final StockService stockService;
    private final WarehouseRepository warehouseRepository;
    private final AuditService auditService;
    private final NotificationService notificationService;
    private final AdminSecurityService adminSecurityService;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final CustomerRepository customerRepository;
    private final com.warehouse.service.DriverService driverService;
    private final com.warehouse.service.VehicleService vehicleService;
    private final com.warehouse.service.DeliveryReceiptService deliveryReceiptService;
    private final ApplicationEventPublisher eventPublisher;
    private final OrderAllocationService orderAllocations;
    private final OrderLinkSuggestionService orderLinkSuggestions;
    private final LinkedOrderProgressService linkedOrders;
    private final PaperSlipService paperSlips;
    private final ReceiptShortages receiptShortages;
    private final ReturnStockRows returnRows;
    private final EntityManager entityManager;

    public StockTransferServiceImpl(StockTransferRepository stockTransferRepository,
                                    StockRepository stockRepository,
                                    ProductRepository productRepository,
                                    WarehouseRepository warehouseRepository,
                                    AuditService auditService,
                                    NotificationService notificationService,
                                    AdminSecurityService adminSecurityService,
                                    StockService stockService,
                                    OrderRepository orderRepository,
                                    OrderStatusHistoryRepository orderStatusHistoryRepository,
                                    CustomerRepository customerRepository,
                                    com.warehouse.service.DriverService driverService,
                                    com.warehouse.service.VehicleService vehicleService,
                                    TransferReturnRepository transferReturnRepository,
                                    com.warehouse.repository.ReturnRequestRepository returnRequestRepository,
                                    com.warehouse.service.DeliveryReceiptService deliveryReceiptService,
                                    ApplicationEventPublisher eventPublisher,
                                    OrderAllocationService orderAllocations,
                                    OrderLinkSuggestionService orderLinkSuggestions,
                                    LinkedOrderProgressService linkedOrders,
                                    PaperSlipService paperSlips,
                                    ReceiptShortages receiptShortages,
                                    ReturnStockRows returnRows,
                                    EntityManager entityManager) {
        this.stockTransferRepository = stockTransferRepository;
        this.transferReturnRepository = transferReturnRepository;
        this.returnRequestRepository = returnRequestRepository;
        this.stockRepository = stockRepository;
        this.productRepository = productRepository;
        this.warehouseRepository = warehouseRepository;
        this.auditService = auditService;
        this.notificationService = notificationService;
        this.adminSecurityService = adminSecurityService;
        this.stockService = stockService;
        this.orderRepository = orderRepository;
        this.orderStatusHistoryRepository = orderStatusHistoryRepository;
        this.customerRepository = customerRepository;
        this.driverService = driverService;
        this.vehicleService = vehicleService;
        this.deliveryReceiptService = deliveryReceiptService;
        this.eventPublisher = eventPublisher;
        this.orderAllocations = orderAllocations;
        this.orderLinkSuggestions = orderLinkSuggestions;
        this.linkedOrders = linkedOrders;
        this.paperSlips = paperSlips;
        this.receiptShortages = receiptShortages;
        this.returnRows = returnRows;
        this.entityManager = entityManager;
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockTransfer> getAllTransfers() {
        logger.debug("Fetching all transfers");
        return stockTransferRepository.findAllOrderByTransferDateDesc();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<StockTransfer> getTransfersPaged(StockTransferFilter filter, Pageable pageable) {
        TransferFilterParams params = TransferFilterParams.from(filter);
        logger.debug("Fetching paged transfers - page: {}, size: {}", pageable.getPageNumber(), pageable.getPageSize());
        // Safe bounds when null so PostgreSQL can infer parameter type (avoids "could not determine data type of parameter")
        LocalDateTime transferDateFrom = filter != null && filter.getTransferDateFrom() != null ? filter.getTransferDateFrom() : LocalDateTime.of(1970, 1, 1, 0, 0);
        LocalDateTime transferDateTo = filter != null && filter.getTransferDateTo() != null ? filter.getTransferDateTo() : LocalDateTime.of(2099, 12, 31, 23, 59, 59);
        LocalDateTime createdAtFrom = filter != null && filter.getCreatedAtFrom() != null ? filter.getCreatedAtFrom() : LocalDateTime.of(1970, 1, 1, 0, 0);
        LocalDateTime createdAtTo = filter != null && filter.getCreatedAtTo() != null ? filter.getCreatedAtTo() : LocalDateTime.of(2099, 12, 31, 23, 59, 59);
        return loadPage(stockTransferRepository.findIdsByFilters(
                null,
                params.status,
                params.scheduledOnly,
                params.transferType,
                params.sourceWarehouseId,
                params.destinationWarehouseId,
                params.startDate,
                params.endDate,
                params.driverNameProvided,
                params.driverPattern,
                params.productNameProvided,
                params.productNamePattern,
                params.skuProvided,
                params.skuPattern,
                params.notesProvided,
                params.notesPattern,
                params.customerProvided,
                params.customerNamePattern,
                params.customerPhonePattern,
                transferDateFrom,
                transferDateTo,
                createdAtFrom,
                createdAtTo,
                pageable), pageable);
    }

    /**
     * Kimlik sayfasını ilişkileriyle birlikte gerçek sayfaya çevirir.
     *
     * <p>Sayfalamanın neden iki aşamalı yapıldığı {@code findIdsByFilters} üzerinde
     * anlatılıyor. Burada dikkat edilecek tek şey sıra: {@code IN} yan tümcesi kimlik
     * sırasını korumuyor, veritabanı satırları istediği düzende döndürebiliyor. Sıralama
     * ilk aşamada (transferDate DESC) belirlendiği için sonuç o sıraya göre yeniden
     * diziliyor; yoksa liste ekranındaki sıra sessizce bozulurdu.</p>
     */
    private Page<StockTransfer> loadPage(Page<Long> idPage, Pageable pageable) {
        List<Long> ids = idPage.getContent();
        if (ids.isEmpty()) {
            return new org.springframework.data.domain.PageImpl<>(List.of(), pageable, idPage.getTotalElements());
        }
        Map<Long, StockTransfer> byId = stockTransferRepository.findAllWithRelationsByIdIn(ids).stream()
                .collect(Collectors.toMap(StockTransfer::getId, t -> t, (a, b) -> a));
        List<StockTransfer> ordered = ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        return new org.springframework.data.domain.PageImpl<>(ordered, pageable, idPage.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StockTransfer> getTransferById(Long id) {
        logger.debug("Fetching transfer by id: {}", id);
        return stockTransferRepository.findByIdWithRelations(id);
    }

    /**
     * Sevkiyatı değiştiren her yol için: sevkiyatı, sonra bağlı siparişini kilitler, ardından
     * ilişkileriyle yükler. Sevkiyat kilitlerden sonra yeniden okunur: beklerken başka bir işlem
     * kapatmış ya da siparişin payını ona devretmiş olabilir. Stoğa dokunmayan yollar da kilitler:
     * kayıt bütün sütunlarıyla yazıldığından, eski okunan durum kapanışı geri alırdı.
     */
    private StockTransfer lockTransferOrThrow(Long id) {
        StockTransfer transfer = stockTransferRepository.lockById(id)
                .orElseThrow(() -> new WarehouseManagementException(ErrorCode.TRANSFER_NOT_FOUND));
        lockOrder(transfer.getOrderId());
        entityManager.refresh(transfer);
        return getTransferByIdOrThrow(id);
    }

    /** Siparişi kilitler ve güncel hâlini okur; bağ yoksa ya da sipariş silinmişse {@code null}. */
    private Order lockOrder(Long orderId) {
        if (orderId == null) return null;
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order != null) entityManager.refresh(order);
        return order;
    }

    /**
     * Stok okumasından önceki kilitler: varsa sipariş, sonra kalemlerin ve siparişin paylarının stok
     * satırları. Bağsız çıkış da kilitler; kilitlemeseydi stok, eksik onaylandıktan sonra ama
     * düşülmeden önce değişebilirdi. Kalemlerin yazılı satırları ayrıca eklenir: deposu ya da ürünü
     * düzeltilmiş satır depo ve ürün aramasında çıkmaz.
     */
    private Order lockOrderAndStock(Long orderId, List<StockTransferItem> items, Warehouse... warehouses) {
        Order order = lockOrder(orderId);
        Set<Long> stockIds = new HashSet<>(stockRepository.findIdsByWarehousesAndProducts(
                Arrays.stream(warehouses).map(Warehouse::getId).toList(),
                items.stream().map(item -> item.getProduct().getId()).distinct().toList()));
        items.stream().map(StockTransferItem::getStockId).filter(Objects::nonNull).forEach(stockIds::add);
        if (order != null) {
            orderAllocations.lockForShipment(orderId, stockIds);
        } else if (!stockIds.isEmpty()) {
            stockRepository.findAllByIdForUpdate(stockIds);
        }
        return order;
    }

    @Override
    @Transactional(readOnly = true)
    public StockTransfer getTransferByIdOrThrow(Long id) {
        logger.debug("Fetching transfer by id or throw: {}", id);
        return stockTransferRepository.findByIdWithRelations(id)
                .orElseThrow(() -> {
                    logger.warn("Transfer not found with id: {}", id);
                    return new WarehouseManagementException(ErrorCode.TRANSFER_NOT_FOUND);
                });
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockTransfer> getTransfersByWarehouse(Long warehouseId, int limit) {
        logger.debug("Fetching transfers by warehouse id: {} (limit {})", warehouseId, limit);
        Warehouse warehouse = findWarehouseOrThrow(warehouseId);
        // Kimlikler önce, ilişkiler sonra: koleksiyonu da fetch eden tek bir sorguda
        // LIMIT çalışmıyor (bkz. findIdsByFilters üzerindeki not).
        List<Long> ids = stockTransferRepository.findIdsByWarehouse(
                warehouse, org.springframework.data.domain.PageRequest.of(0, limit));
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, StockTransfer> byId = stockTransferRepository.findAllWithRelationsByIdIn(ids).stream()
                .collect(Collectors.toMap(StockTransfer::getId, t -> t, (a, b) -> a));
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockTransfer> getTransfersByProduct(Long productId) {
        logger.debug("Fetching transfers by product id: {}", productId);
        Product product = findProductOrThrow(productId);
        return stockTransferRepository.findByProduct(product);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockTransfer> getTransfersByStatus(TransferStatus status) {
        logger.debug("Fetching transfers by status: {}", status);
        return stockTransferRepository.findByStatus(status);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockTransfer> getTransfersForCurrentUser() {
        String username = CurrentUser.usernameOrSystem();
        logger.debug("Fetching transfers for user: {}", username);
        return stockTransferRepository.findAllByCreatedByOrderByTransferDateDesc(username);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<StockTransfer> getTransfersForCurrentUserPaged(StockTransferFilter filter, Pageable pageable) {
        String username = CurrentUser.usernameOrSystem();
        TransferFilterParams params = TransferFilterParams.from(filter);
        logger.debug("Fetching paged transfers for user: {} - page: {}", username, pageable.getPageNumber());
        LocalDateTime transferDateFrom = filter != null && filter.getTransferDateFrom() != null ? filter.getTransferDateFrom() : LocalDateTime.of(1970, 1, 1, 0, 0);
        LocalDateTime transferDateTo = filter != null && filter.getTransferDateTo() != null ? filter.getTransferDateTo() : LocalDateTime.of(2099, 12, 31, 23, 59, 59);
        LocalDateTime createdAtFrom = filter != null && filter.getCreatedAtFrom() != null ? filter.getCreatedAtFrom() : LocalDateTime.of(1970, 1, 1, 0, 0);
        LocalDateTime createdAtTo = filter != null && filter.getCreatedAtTo() != null ? filter.getCreatedAtTo() : LocalDateTime.of(2099, 12, 31, 23, 59, 59);
        return loadPage(stockTransferRepository.findIdsByFilters(
                username,
                params.status,
                params.scheduledOnly,
                params.transferType,
                params.sourceWarehouseId,
                params.destinationWarehouseId,
                params.startDate,
                params.endDate,
                params.driverNameProvided,
                params.driverPattern,
                params.productNameProvided,
                params.productNamePattern,
                params.skuProvided,
                params.skuPattern,
                params.notesProvided,
                params.notesPattern,
                params.customerProvided,
                params.customerNamePattern,
                params.customerPhonePattern,
                transferDateFrom,
                transferDateTo,
                createdAtFrom,
                createdAtTo,
                pageable), pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public StockTransferSummary getTransferSummary(StockTransferFilter filter, boolean currentUserOnly) {
        TransferFilterParams params = TransferFilterParams.from(filter);
        String createdBy = currentUserOnly ? CurrentUser.usernameOrSystem() : null;

        // Planlı teslimatlar kendi kovasında toplanıyor ve PENDING / IN_TRANSIT
        // sayaçlarından düşülüyor. Aksi hâlde aynı kayıt listede "Planlandı" rozetiyle
        // görünürken sayaçta "Yolda" olarak sayılır, iki ekran birbirini tutmazdı.
        long scheduledCount = 0L;
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        for (StockTransferRepository.StatusCountProjection row
                : stockTransferRepository.countByFiltersGroupedStatus(
                        createdBy,
                        params.status,
                        params.scheduledOnly,
                        params.transferType,
                        params.sourceWarehouseId,
                        params.destinationWarehouseId,
                        params.startDate,
                        params.endDate,
                        params.driverNameProvided,
                        params.driverPattern,
                        params.productNameProvided,
                        params.productNamePattern,
                        params.skuProvided,
                        params.skuPattern,
                        params.customerProvided,
                        params.customerNamePattern,
                        params.customerPhonePattern)) {
            if (row.getScheduled() == 1) {
                scheduledCount += row.getCount();
            } else {
                statusCounts.merge(row.getStatus().name(), row.getCount(), Long::sum);
            }
        }
        statusCounts.put(SCHEDULED_COUNT_KEY, scheduledCount);

        Map<String, Long> typeCounts = stockTransferRepository.countByFiltersGroupedTransferType(
                        createdBy,
                        params.status,
                        params.scheduledOnly,
                        params.transferType,
                        params.sourceWarehouseId,
                        params.destinationWarehouseId,
                        params.startDate,
                        params.endDate,
                        params.driverNameProvided,
                        params.driverPattern,
                        params.productNameProvided,
                        params.productNamePattern,
                        params.skuProvided,
                        params.skuPattern,
                        params.customerProvided,
                        params.customerNamePattern,
                        params.customerPhonePattern)
                .stream()
                .collect(Collectors.toMap(
                        tc -> tc.getTransferType() != null ? tc.getTransferType().name() : TransferType.WAREHOUSE.name(),
                        StockTransferRepository.TransferTypeCountProjection::getCount));

        return new StockTransferSummary(statusCounts, typeCounts);
    }

    @Override
    public StockTransfer createTransfer(StockTransfer transfer) {
        return createTransfer(transfer, ShortagePolicy.REJECT);
    }

    /**
     * @param policy {@code ALLOW} ise yeterliliğe burada bakılmaz, eksik satır açılır: depo çıkışı aynı
     *               işlemde hemen rezerve edilir ya da tamamlanır, eksik orada bir kez sorulur.
     */
    private StockTransfer createTransfer(StockTransfer transfer, ShortagePolicy policy) {
        logger.info("Creating new transfer");
        Warehouse sourceWarehouse = findWarehouseOrThrow(transfer.getSourceWarehouse().getId());
        List<StockTransferItem> normalizedItems = resolveTransferItems(transfer);
        TransferType transferType = validateTransferCreation(transfer, normalizedItems);

        Warehouse destinationWarehouse = null;
        if (transferType == TransferType.WAREHOUSE) {
            destinationWarehouse = findWarehouseOrThrow(transfer.getDestinationWarehouse().getId());
            EntityValidator.validateWarehousesDifferent(sourceWarehouse, destinationWarehouse);
        } else if (transfer.getDestinationWarehouse() != null && transfer.getDestinationWarehouse().getId() != null) {
            destinationWarehouse = findWarehouseOrThrow(transfer.getDestinationWarehouse().getId());
        }

        validateCustomerLink(transfer.getCustomerId());
        resolveLinkedOrder(transfer, transferType);
        if (policy == ShortagePolicy.ALLOW) openMissingRows(sourceWarehouse, normalizedItems);
        Order order = lockOrderAndStock(transfer.getOrderId(), normalizedItems, sourceWarehouse);
        Map<String, Stock> sourceStocks = loadSourceStocks(sourceWarehouse, normalizedItems);
        if (policy == ShortagePolicy.REJECT) {
            ShortageApproval.none().require(demandsOf(order, normalizedItems, sourceStocks));
        }
        if (isConsignment(sourceWarehouse)) {
            // Numara sonradan boşalırsa müşterinin satırı silinmiş demektir; baştan boş kalsaydı bu
            // ayırt edilemez, mal başka müşterinin satırından düşerdi.
            normalizedItems.forEach(item -> item.setStockId(sourceStocks.get(stockKey(item)).getId()));
        }

        transfer.setSourceWarehouse(sourceWarehouse);
        transfer.setDestinationWarehouse(destinationWarehouse);
        transfer.setItems(normalizedItems);
        transfer.setQuantity(calculateTotalQuantity(normalizedItems));
        transfer.setProduct(normalizedItems.size() == 1 ? normalizedItems.get(0).getProduct() : null);
        transfer.setTransferType(transferType);
        String username = CurrentUser.usernameOrSystem();
        transfer.setCreatedBy(username);
        transfer.setStatus(TransferStatus.PENDING);
        boolean isAdminUser = isCurrentUserAdmin();

        // For non-admin users, create an approval request
        if (!isAdminUser) {
            transfer.setApprovalStatus(TransferApprovalStatus.PENDING);
            transfer.setApprovalRequestedBy(username);
            transfer.setApprovalRequestedAt(LocalDateTime.now());
            transfer.setApprovalNote("START_REQUEST");
        } else {
            transfer.setApprovalStatus(TransferApprovalStatus.NONE);
        }

        StockTransfer saved = recordCarrierInDirectory(stockTransferRepository.save(transfer));
        AuditMetadata metadata = buildTransferMetadata(saved);
        auditService.log(AuditAction.TRANSFER_CREATE, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                String.format("Transfer oluşturuldu: %s | Ürünler=%s",
                        describeRoute(saved), describeItems(saved)),
                metadata);
        
        if (isAdminUser) {
            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_CREATED_TITLE,
                    String.format("Kullanıcı %s, %s yönünde %s transferi oluşturdu. Ürünler: %s", username,
                            describeRoute(saved), transferType == TransferType.CUSTOMER_DELIVERY ? "müşteri sevkiyatı" : "depo", describeItems(saved)),
                    saved));
        } else {
            // Notify admins about the transfer approval request
            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_APPROVAL_REQUESTED_TITLE,
                    String.format("Kullanıcı %s, %s yönünde %s transferi için onay talep etti. Ürünler: %s",
                            username, describeRoute(saved),
                            transferType == TransferType.CUSTOMER_DELIVERY ? "müşteri sevkiyatı" : "depo",
                            describeItems(saved)),
                    saved));
        }
        logger.info("Transfer created successfully with id: {}", saved.getId());
        
        // Fetch with relations again to avoid LazyInitializationException in mapper
        return stockTransferRepository.findByIdWithRelations(saved.getId())
                .orElse(saved);
    }

    /**
     * Files the carrier into the driver and vehicle directories so the next transfer can
     * offer them back instead of making the operator retype name, TC, phone and plate. The
     * directory links let duplicates be merged later without touching this transfer's own
     * record of who drove.
     *
     * <p>Both {@code recordUsage} calls ignore blanks, so a depot exit with no carrier yet
     * passes through untouched and gets filed the moment {@link #assignCarrier} runs.</p>
     */
    private StockTransfer recordCarrierInDirectory(StockTransfer saved) {
        com.warehouse.entity.Driver directoryEntry = driverService.recordUsage(
                saved.getDriverName(), saved.getDriverTcId(),
                saved.getDriverPhone(), saved.getVehiclePlate());
        com.warehouse.entity.Vehicle vehicleEntry = vehicleService.recordUsage(saved.getVehiclePlate());
        boolean linksChanged = false;
        if (directoryEntry != null && saved.getDriverId() == null) {
            saved.setDriverId(directoryEntry.getId());
            linksChanged = true;
        }
        if (vehicleEntry != null && saved.getVehicleId() == null) {
            saved.setVehicleId(vehicleEntry.getId());
            linksChanged = true;
        }
        if (linksChanged) {
            saved = stockTransferRepository.save(saved);
        }
        // Driving a vehicle is what assigns it: the pairing the operator actually used becomes
        // the pairing the transfer form offers next time.
        if (directoryEntry != null && vehicleEntry != null) {
            vehicleService.linkQuietly(directoryEntry.getId(), vehicleEntry.getId());
        }
        return saved;
    }

    @Override
    public StockTransfer createServiceHandover(ServiceHandoverRequest request) {
        // Yönetici ve stok çıkış rolü. Kapı controller'da da var; burada tekrarlanıyor çünkü
        // taşıyıcısı olmayan bir sevkiyat yazan tek yol bu ve servis katmanının başka bir
        // yerinden kazara çağrılabilir hâle gelmemeli.
        //
        // Stok çıkış rolünün burada olmasının sebebi rol adının kendisi: makbuz, mal depodan
        // fiziken çıkarken tezgâhta imzalanıyor ve bunu yapan kişi çoğunlukla depo görevlisi.
        if (!isCurrentUserAdmin() && !isCurrentUserStockOut()) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                    "Depo çıkış makbuzu yalnızca yönetici veya stok çıkış yetkisi olan "
                            + "kullanıcı tarafından düzenlenebilir.");
        }

        boolean fromPaperSlip = request.getPaperSlipNo() != null;
        if (fromPaperSlip && request.getScheduledDeliveryAt() != null) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    BusinessMessages.SLIP_CANNOT_BE_PLANNED);
        }
        if (fromPaperSlip && request.getHandedOverAt() == null) {
            // Bugün varsayılmaz: fiş sonradan giriliyor ve malın gerçekten çıktığı gün üzerinde yazıyor.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR, BusinessMessages.SLIP_DATE_REQUIRED);
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime handedOverAt = request.getHandedOverAt() != null
                ? request.getHandedOverAt()
                : now;
        if (handedOverAt.isAfter(now.plusMinutes(5))) {
            // Bu alan belgenin tarihi: mal ne zaman çıktıysa o. İleri tarih burada değil,
            // scheduledDeliveryAt'te ifade ediliyor — ikisini aynı alana yığmak "geçmişte
            // çıktı" ile "gelecekte çıkacak"ı ayırt edilemez hâle getirirdi.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    fromPaperSlip ? BusinessMessages.SLIP_DATE_IN_FUTURE
                            : "Belge tarihi ileri bir tarih olamaz. İleri tarihli teslimat için "
                            + "\"Planlanan Teslim Tarihi\" alanını kullanın.");
        }

        LocalDateTime scheduledDeliveryAt = request.getScheduledDeliveryAt();
        boolean scheduled = scheduledDeliveryAt != null;
        if (scheduled && !scheduledDeliveryAt.isAfter(now)) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Planlanan teslim tarihi gelecekte olmalıdır. Mal şu anda çıkıyorsa "
                            + "planlı teslimat seçeneğini kapatın.");
        }
        refuseSets(request.getItems());
        if (fromPaperSlip) {
            paperSlips.requireUnused(request.getSourceWarehouseId(), request.getPaperSlipNo(), null);
        } else {
            refuseRecordOnly(request.getItems());
        }
        requireOrderDecision(request);

        StockTransfer transfer = new StockTransfer();
        if (fromPaperSlip) writePaperSlip(transfer, request.getPaperSlipNo());
        Warehouse source = new Warehouse();
        source.setId(request.getSourceWarehouseId());
        transfer.setSourceWarehouse(source);
        transfer.setTransferType(TransferType.CUSTOMER_DELIVERY);
        transfer.setCarrierPending(true);

        transfer.setHandoverToName(TurkishText.toTitleCase(request.getHandoverToName()));
        transfer.setHandoverToPhone(trimToNull(request.getHandoverToPhone()));
        transfer.setHandedOverBy(TurkishText.toTitleCase(request.getHandedOverBy()));

        transfer.setCustomerFullName(TurkishText.toTitleCase(request.getCustomerFullName()));
        transfer.setCustomerPhone(request.getCustomerPhone().trim());
        transfer.setCustomerAddress(request.getCustomerAddress().trim());
        transfer.setOrderId(request.getOrderId());
        transfer.setCustomerId(request.getCustomerId());
        transfer.setNotes(trimToNull(request.getNotes()));
        transfer.setTransferDate(handedOverAt);
        transfer.setScheduledDeliveryAt(scheduledDeliveryAt);

        List<StockTransferItem> items = new ArrayList<>();
        for (ServiceHandoverRequest.Item line : request.getItems()) {
            StockTransferItem item = new StockTransferItem();
            item.setStockId(line.getStockId());
            Product product = new Product();
            product.setId(line.getProductId());
            item.setProduct(product);
            item.setQuantity(line.getQuantity());
            if (line.getStockDecision() == SlipStockDecision.RECORD_ONLY) {
                item.setUntouchedQuantity(line.getQuantity());
            }
            item.setTransfer(transfer);
            items.add(item);
        }
        transfer.setItems(items);

        // Created and completed in one go. The goods are physically out of the building the
        // moment the paper is signed, so leaving the shipment PENDING or IN_TRANSIT would put
        // the warehouse count above what is on the shelves. completeTransfer runs the same
        // deduction and audit path as any other shipment — there is no second way for stock to
        // leave, and therefore no way for these goods to be deducted twice when the carrier is
        // filled in later.
        StockTransfer created = clearStartApprovalForHandover(createTransfer(transfer, ShortagePolicy.ALLOW));
        if (fromPaperSlip) requireStockDecisions(created, request.getItems());
        ShortageApproval approval = ShortageApproval.of(request.getAcknowledgedShortages());

        if (scheduled) {
            // Mal depoda duruyor. Stoktan düşmek sayımı bozar; hiç dokunmamak aynı malın
            // bir başkasına satılmasına izin verir. Arada duran hâl rezervasyon ve onu
            // kuran yol zaten var — burada sevkiyat rezerve edilip teslim gününe bırakılıyor.
            return reserveForScheduledDelivery(created, approval);
        }

        return completeTransfer(created.getId(),
                "Servise teslim edildi — taşıyıcı sonradan belirlenecek", approval);
    }

    private static void writePaperSlip(StockTransfer transfer, String slipNo) {
        transfer.setPaperSlipNo(slipNo.trim());
        transfer.setPaperSlipKey(PaperSlipService.keyOf(slipNo));
    }

    /**
     * Setin kendi stoğu yoktur, siparişte üyeleri ayrılır. Makbuza set yazılsaydı setin satırı eksiye
     * düşer, binadan çıkan üyeler ise satışta kalmaya devam ederdi.
     */
    private void refuseSets(List<ServiceHandoverRequest.Item> lines) {
        List<Long> productIds = lines.stream().map(ServiceHandoverRequest.Item::getProductId).distinct().toList();
        productRepository.findAllById(productIds).stream()
                .filter(product -> product.getProductType() == ProductType.BUNDLE)
                .findFirst()
                .ifPresent(set -> {
                    throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                            String.format(BusinessMessages.SET_HAS_NO_STOCK, set.getName()));
                });
    }

    /** Seçim yalnızca fişe yeni yazılan adette geçerlidir; başka yerde yok sayılsaydı mal kullanıcıya rağmen düşerdi. */
    private static void refuseRecordOnly(List<ServiceHandoverRequest.Item> lines) {
        if (lines.stream().anyMatch(line -> line.getStockDecision() == SlipStockDecision.RECORD_ONLY)) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    BusinessMessages.RECORD_ONLY_NEEDS_NEW_UNITS);
        }
    }

    /** Yeni fişin stoktan düşecek kalemlerinde seçimleri denetler ({@link #requireChoices}). */
    private void requireStockDecisions(StockTransfer slip, List<ServiceHandoverRequest.Item> lines) {
        Map<Long, List<ServiceHandoverRequest.Item>> byProduct = lines.stream().collect(Collectors.groupingBy(
                ServiceHandoverRequest.Item::getProductId, LinkedHashMap::new, Collectors.toList()));
        // Tamamı siparişin tesliminde düşmüş ürün buradan düşmez, sorulacak bir şey de kalmaz.
        Map<Long, Integer> delivered = deliveredWithoutShipment(
                lockOrder(slip.getOrderId()), slip, slip.getItems());
        byProduct.entrySet().removeIf(product -> product.getValue().stream()
                .mapToLong(ServiceHandoverRequest.Item::getQuantity).sum()
                <= delivered.getOrDefault(product.getKey(), 0));

        Map<Long, Product> products = slip.getItems().stream().map(StockTransferItem::getProduct)
                .collect(Collectors.toMap(Product::getId, product -> product, (first, same) -> first));
        requireChoices(slip, byProduct.entrySet().stream().map(product -> new SlipChoice(
                products.get(product.getKey()),
                product.getValue().stream().anyMatch(line -> line.getStockDecision() == null),
                product.getValue().stream()
                        .anyMatch(line -> line.getStockDecision() == SlipStockDecision.RECORD_ONLY))).toList());
    }

    /** Stoktan düşecek ürün için formdan gelen seçim. */
    private record SlipChoice(Product product, boolean undecided, boolean recordOnly) {}

    /**
     * Fiş tarihinden sonra stoğu elle düzeltilmiş ürünlerde, malın stoktan düşüp düşmeyeceği seçilmiş
     * olmalıdır. Düzeltme yoksa kalem yalnızca makbuza yazılamaz; yazılabilseydi çıkan mal stoktan hiç
     * düşmezdi.
     *
     * <p>Satırlar kilitlendikten sonra çağrılır: önce bakılsaydı araya giren düzeltme görülmez, mal iki
     * kez düşerdi.</p>
     */
    private void requireChoices(StockTransfer slip, List<SlipChoice> choices) {
        Set<Long> corrected = paperSlips.correctionsAfter(slip.getSourceWarehouse().getId(), slip.getTransferDate(),
                        choices.stream().map(choice -> choice.product().getId()).collect(Collectors.toSet())).stream()
                .map(SlipCorrectionDto::productId).collect(Collectors.toSet());
        Set<String> undecided = new LinkedHashSet<>();
        for (SlipChoice choice : choices) {
            String name = choice.product().getName();
            if (corrected.contains(choice.product().getId())) {
                if (choice.undecided()) undecided.add(name);
            } else if (choice.recordOnly()) {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        String.format(BusinessMessages.SLIP_STOCK_NOT_CORRECTED, name));
            }
        }
        if (!undecided.isEmpty()) {
            throw new WarehouseManagementException(ErrorCode.SLIP_STOCK_DECISION_REQUIRED,
                    String.format(BusinessMessages.SLIP_STOCK_CORRECTED, String.join(", ", undecided)));
        }
    }

    /**
     * Makbuzun siparişle ilişkisi belli olmadan stok oynamaz.
     *
     * <p>Bağlanan sipariş stok satırlarından önce kilitlenir ve durumu güncel satırdan okunur: form
     * açıkken iptal ya da teslim edilmiş olabilir. Bağlanmadan kesilen makbuzda ise, telefonu
     * eşleşen açık sipariş varken karar istenir; yoksa aynı mal sipariş teslim edilince ikinci kez
     * düşerdi. Elle fiş geçmişteki bir çıkışı anlattığı için orada teslim edilmiş sipariş ve siparişe
     * kesilmiş makbuz da sorulur.</p>
     */
    private void requireOrderDecision(ServiceHandoverRequest request) {
        List<Long> productIds = request.getItems().stream()
                .map(ServiceHandoverRequest.Item::getProductId).toList();
        boolean fromPaperSlip = request.getPaperSlipNo() != null;
        if (request.getOrderId() != null) {
            // Bulunamayan siparişi createTransfer kendi mesajıyla reddeder.
            Order order = lockOrder(request.getOrderId());
            if (order != null) requireLinkable(order, productIds, fromPaperSlip);
            return;
        }
        if (Boolean.TRUE.equals(request.getOrderLinkDeclined())) return;
        if (orderLinkSuggestions.hasPhoneMatch(productIds, request.getCustomerPhone())) {
            throw new WarehouseManagementException(ErrorCode.ORDER_LINK_DECISION_REQUIRED);
        }
        if (!fromPaperSlip) return;
        if (orderLinkSuggestions.hasDeliveredPhoneMatch(productIds, request.getCustomerPhone())) {
            throw new WarehouseManagementException(ErrorCode.ORDER_LINK_DECISION_REQUIRED,
                    BusinessMessages.SLIP_MATCHES_DELIVERED_ORDER);
        }
        orderLinkSuggestions.receiptWarning(productIds, request.getCustomerPhone()).ifPresent(warning -> {
            throw new WarehouseManagementException(ErrorCode.ORDER_LINK_DECISION_REQUIRED, warning);
        });
    }

    /**
     * Durum tek başına yetmez: form açıkken payın tamamı başka bir sevkiyata gitmiş olabilir.
     * Hiçbir adedi karşılamayan makbuz bağlansaydı aynı sipariş için stoktan ikinci bir mal çıkardı.
     *
     * <p>Elle fiş, malı kendi tesliminde düşmüş siparişe de bağlanır: fişteki mal odur, yeniden düşmez.</p>
     */
    private void requireLinkable(Order order, List<Long> productIds, boolean fromPaperSlip) {
        OrderStatus status = order.getStatus();
        if (status == OrderStatus.PENDING_PAYMENT) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    BusinessMessages.CONFIRM_PAYMENT_FIRST);
        }
        if (LINKABLE_TO_HANDOVER.contains(status)
                && orderAllocations.hasClaimable(order.getId(), productIds)) return;
        if (fromPaperSlip && status == OrderStatus.DELIVERED
                && orderAllocations.hasDeliveredUnits(List.of(order.getId()), productIds)) return;
        if (fromPaperSlip) {
            // Bağlamadan devam etmek ancak fiş o makbuzdan ayrı bir çıkışsa doğrudur.
            orderLinkSuggestions.receiptWarning(productIds, order.getId()).ifPresent(warning -> {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR, warning);
            });
        }
        // Teslim edilmiş siparişte bağlamadan devam etmek önerilmez: malı teslimde düşmüş olabilir.
        boolean stillOpen = LINKABLE_TO_HANDOVER.contains(status) && status != OrderStatus.DELIVERED;
        throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                stillOpen ? BusinessMessages.ORDER_HAS_NOTHING_LEFT : BusinessMessages.ORDER_STATUS_CHANGED);
    }

    /**
     * Planlı çıkışın stok tarafı: mal rezerve edilir, sevkiyat teslim gününü bekler.
     *
     * <p>{@link #startTransfer} ile aynı rezervasyon adımlarını yapıyor ama onu çağırmıyor:
     * o metot sevkiyatı "yola çıktı" sayıp bağlı siparişi SHIPPED'e çekiyor. Planlı çıkışta
     * mal hâlâ depoda; müşteriye teslim gününden günler önce "kargonuz yola çıktı" demek
     * yanlış bilgi vermek olurdu. Sipariş durumu teslimat kapandığında
     * {@link #completeTransfer} tarafından DELIVERED'a çekiliyor.</p>
     *
     * <p>Durum yine IN_TRANSIT. Tabloya yeni bir durum eklemek yerine mevcut "rezerve
     * tutuluyor" hâli kullanılıyor, çünkü tamamlama ve iptal yolları bu durumu zaten doğru
     * işliyor: planlı sevkiyat iptal edilince rezervasyon kendiliğinden geri bırakılıyor,
     * tamamlanınca rezerveden düşülüyor. Ekranlarda "Yolda" değil "Planlandı" yazmasını
     * sağlayan şey durum değil, {@code scheduledDeliveryAt} alanının dolu olması.</p>
     */
    private StockTransfer reserveForScheduledDelivery(StockTransfer created, ShortageApproval approval) {
        reserveAndPutOnTheRoad(created, approval);
        StockTransfer saved = stockTransferRepository.save(created);

        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_START, DomainEntityType.StockTransfer.name(),
                saved.getId(), username,
                String.format("Planlı depo çıkışı: %s tarihinde teslim edilmek üzere rezerve edildi | Ürünler=%s",
                        formatScheduled(saved.getScheduledDeliveryAt()), describeItems(saved)),
                buildTransferMetadata(saved));
        notificationService.create(buildTransferNotification(
                NotificationMessages.DELIVERY_SCHEDULED_TITLE,
                String.format("%s adına planlı depo çıkışı oluşturuldu. Teslim tarihi: %s. "
                                + "Ürünler rezerve edildi, stoktan teslimat onaylandığında düşecek. Ürünler: %s",
                        saved.getCustomerFullName(), formatScheduled(saved.getScheduledDeliveryAt()),
                        describeItems(saved)),
                saved));

        // Hatırlatma taraması commit sonrasına bırakılıyor: bugüne ya da yarına planlanmış
        // bir teslimatın hatırlatması sabahki job'ı bekleyemez, o tren kaçmış olur.
        eventPublisher.publishEvent(new ScheduledDeliveryPlannedEvent(this, saved.getId()));

        logger.info("Scheduled handover created. transferId={}, scheduledFor={}",
                saved.getId(), saved.getScheduledDeliveryAt());
        return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
    }

    /**
     * Sevkiyatı IN_TRANSIT yapar ve mallarını ayırır. Bağlı siparişin zaten ayırdığı adet bir
     * daha rezerve edilmez, yalnızca sahiplenilir; sevkiyat kalanı için kendi rezervesini açar.
     *
     * <p>Durum kalemlerden önce değişir: sahiplenilen pay yoldaki sevkiyatlardan sayıldığı için
     * aynı ürünün ikinci satırı birincinin aldığını ancak böyle görür.</p>
     */
    private void reserveAndPutOnTheRoad(StockTransfer transfer, ShortageApproval approval) {
        List<StockTransferItem> items = getTransferItemsOrFallback(transfer);
        Order order = lockOrderAndStock(transfer.getOrderId(), items, transfer.getSourceWarehouse());
        Map<String, Stock> sourceStocks = loadSourceStocks(transfer.getSourceWarehouse(), items);
        approval.require(demandsOf(order, items, sourceStocks));
        transfer.setStatus(TransferStatus.IN_TRANSIT);
        for (StockTransferItem item : items) {
            Stock sourceStock = sourceStocks.get(stockKey(item));
            // Satır her zaman sabitlenir: numara sonradan boşalırsa ayrılan satır silinmiş demektir.
            item.setStockId(sourceStock.getId());
            if (order != null) {
                int claimed = orderAllocations.claimForShipment(
                        order, item.getProduct().getId(), sourceStock, item.getQuantity());
                item.setOrderQuantity(claimed);
            }
            int own = ownReservation(item);
            if (own > 0) {
                reserveStockForTransfer(sourceStock, own, transfer);
            }
        }
    }

    /** Kalemlerin satırlarından istediği adetler; bağlı siparişin payı kullanılabilir sayılır. */
    private List<Demand> demandsOf(Order order, List<StockTransferItem> items, Map<String, Stock> stocks) {
        Set<Long> counted = new HashSet<>();
        return items.stream().map(item -> {
            Stock stock = stocks.get(stockKey(item));
            return new Demand(stock, item.getQuantity(), orderClaimOnce(order, item.getProduct().getId(), stock, counted));
        }).toList();
    }

    /**
     * Siparişin bu satırda ayrılmış duran, başka sevkiyata söz verilmemiş adedi. Eksik hesabı
     * kalemleri topladığı için satırın yalnızca ilk kaleminde sayılır.
     */
    private int orderClaimOnce(Order order, Long productId, Stock row, Set<Long> counted) {
        if (order == null || !counted.add(row.getId())) return 0;
        return orderAllocations.claimableOnRow(order.getId(), productId, row.getId());
    }

    /**
     * Depoda kaydı olmayan ürünler için satır açar; emanet depoda açılmaz, malın sahibi bilinmez.
     * Numara sırası, aynı ürünleri açan iki makbuzun birbirini kilitlemesini önler.
     */
    private void openMissingRows(Warehouse warehouse, List<StockTransferItem> items) {
        if (isConsignment(warehouse)) return;
        items.stream().filter(item -> item.getStockId() == null)
                .map(item -> item.getProduct().getId()).distinct().sorted()
                .forEach(productId -> stockRepository.openRowIfMissing(productId, warehouse.getId()));
    }

    /** Yoldaki kalemin, siparişin payı dışında kendi ayırdığı adet. */
    private static int ownReservation(StockTransferItem item) {
        return item.getQuantity() - item.getOrderQuantity();
    }

    /** {@link #ownReservation} adedinin bu satırda duran kısmı; silinenin yerine açılan satırda yoktur. */
    private static int ownReservationOn(Stock row, StockTransferItem item) {
        if (row == null) return 0;
        // Kaydı olmayan kalem, tek ürünlü eski sevkiyatın başlığından üretilir ve satır numarası taşımaz.
        boolean reservedHere = item.getId() == null || row.getId().equals(item.getStockId());
        return reservedHere ? ownReservation(item) : 0;
    }

    @Override
    public StockTransfer rescheduleDelivery(Long transferId, LocalDateTime scheduledDeliveryAt, String reason) {
        if (!isCurrentUserAdmin() && !isCurrentUserStockOut()) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                    "Teslim tarihi yalnızca yönetici veya stok çıkış yetkisi olan "
                            + "kullanıcı tarafından değiştirilebilir.");
        }
        StockTransfer transfer = lockTransferOrThrow(transferId);
        if (transfer.getScheduledDeliveryAt() == null) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu sevkiyat planlı bir teslimat değil; teslim tarihi değiştirilemez.");
        }
        if (transfer.getStatus() == TransferStatus.COMPLETED
                || transfer.getStatus() == TransferStatus.CANCELLED) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Kapanmış bir sevkiyatın teslim tarihi değiştirilemez.");
        }
        if (scheduledDeliveryAt == null || !scheduledDeliveryAt.isAfter(LocalDateTime.now())) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Yeni teslim tarihi gelecekte olmalıdır.");
        }

        LocalDateTime previous = transfer.getScheduledDeliveryAt();
        transfer.setScheduledDeliveryAt(scheduledDeliveryAt);
        // Damgalar sıfırlanıyor: yeni tarihin kendi "yarın teslim" uyarısı olmalı. Eski
        // damgalar kalsaydı ertelenen her teslimat sessizleşir — tam da izlenmesi gereken
        // kayıtlar bildirim akışından düşerdi.
        transfer.setReminderDayBeforeAt(null);
        transfer.setReminderDueDayAt(null);
        transfer.setReminderOverdueAt(null);

        String note = trimToNull(reason);
        StockTransfer saved = stockTransferRepository.save(transfer);
        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_UPDATE, DomainEntityType.StockTransfer.name(),
                saved.getId(), username,
                String.format("Teslim tarihi değiştirildi: %s → %s%s",
                        formatScheduled(previous), formatScheduled(scheduledDeliveryAt),
                        note != null ? " | Sebep: " + note : ""),
                buildTransferMetadata(saved));
        notificationService.create(buildTransferNotification(
                NotificationMessages.DELIVERY_RESCHEDULED_TITLE,
                String.format("#%d numaralı planlı teslimat %s tarihinden %s tarihine alındı.%s",
                        saved.getId(), formatScheduled(previous), formatScheduled(scheduledDeliveryAt),
                        note != null ? " Sebep: " + note : ""),
                saved));
        eventPublisher.publishEvent(new ScheduledDeliveryPlannedEvent(this, saved.getId()));

        return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
    }

    /** Bildirim ve denetim metinlerinde kullanılan kısa tarih biçimi. */
    private static String formatScheduled(LocalDateTime value) {
        return value == null ? "-" : value.format(SCHEDULED_DATE_FORMAT);
    }

    @Override
    public StockTransfer assignCarrier(Long transferId, CarrierAssignmentRequest request) {
        StockTransfer transfer = lockTransferOrThrow(transferId);
        if (!transfer.isCarrierPending()) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu sevkiyatın taşıyıcı bilgisi zaten girilmiş.");
        }
        if (transfer.getStatus() == TransferStatus.CANCELLED) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "İptal edilmiş sevkiyata taşıyıcı atanamaz.");
        }

        transfer.setDriverName(request.getDriverName().trim());
        transfer.setDriverTcId(request.getDriverTcId().trim());
        transfer.setDriverPhone(request.getDriverPhone().trim());
        transfer.setVehiclePlate(request.getVehiclePlate().trim()
                .toUpperCase(java.util.Locale.forLanguageTag("tr-TR")));
        transfer.setCarrierPending(false);

        StockTransfer saved = recordCarrierInDirectory(stockTransferRepository.save(transfer));
        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_UPDATE, DomainEntityType.StockTransfer.name(),
                saved.getId(), username,
                String.format("Taşıyıcı bilgisi girildi: %s / %s (#%d)",
                        saved.getDriverName(), saved.getVehiclePlate(), saved.getId()),
                buildTransferMetadata(saved));
        // Kâğıdın kapanış paragrafı "taşıyıcı belirlendiğinde bu belgenin kaydına işlenir"
        // diyor; kaydı burada tamamlıyoruz. Makbuz henüz basılmamışsa yapacak bir şey yok,
        // basıldığında sevkiyattan güncel anlık görüntü zaten alınıyor.
        deliveryReceiptService.noteCarrier(saved.getId());

        logger.info("Carrier assigned to transfer id: {}", saved.getId());

        return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
    }

    @Override
    public StockTransfer updateHandoverContents(Long transferId,
                                                com.warehouse.dto.HandoverContentsUpdateRequest request) {
        // Yalnızca yönetici: bu işlem geçmişe dönük stok hareketi yaratıyor, iade kaydıyla
        // aynı ağırlıkta. Tezgâhtaki görevli hatayı fark ettiğinde yöneticiye iletir.
        if (!isCurrentUserAdmin()) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                    "Depo çıkış makbuzunun içeriği yalnızca yönetici tarafından düzenlenebilir.");
        }
        StockTransfer transfer = lockTransferOrThrow(transferId);
        requireEditableHandover(transfer, request.getExpectedUpdatedAt());

        Warehouse oldWarehouse = transfer.getSourceWarehouse();
        Warehouse newWarehouse = findWarehouseOrThrow(request.getSourceWarehouseId());
        boolean warehouseChanged = !Objects.equals(oldWarehouse.getId(), newWarehouse.getId());
        String oldSlipNo = transfer.getPaperSlipNo();
        String newSlipNo = request.getPaperSlipNo() == null ? oldSlipNo : request.getPaperSlipNo().trim();
        boolean slipChanged = !Objects.equals(oldSlipNo, newSlipNo);
        List<StockTransferItem> oldItems = new ArrayList<>(getTransferItemsOrFallback(transfer));
        // Mal aynı kalıyorsa kalemlere ait hiçbir engel aranmaz. Aransaydı iadesi olan ya da stok
        // satırı silinmiş makbuzun yanlış numarası düzeltilemez, o numaralı asıl fiş girilemezdi.
        boolean slipOnly = slipChanged && !warehouseChanged
                && sameLines(oldWarehouse, oldItems, request.getItems());
        if (!slipOnly) {
            requireEditableLines(transfer);
            refuseSets(request.getItems());
        }
        boolean reserved = transfer.getStatus() == TransferStatus.IN_TRANSIT;
        // Yoldaki mal henüz stoktan düşmediği için orada seçilecek bir şey yoktur.
        boolean stockDecisionsApply = newSlipNo != null && !reserved && !slipOnly;
        if (!stockDecisionsApply) refuseRecordOnly(request.getItems());
        if (slipChanged && transfer.getScheduledDeliveryAt() != null) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    BusinessMessages.SLIP_CANNOT_BE_PLANNED);
        }
        if (newSlipNo != null && (slipChanged || warehouseChanged)) {
            paperSlips.requireUnused(newWarehouse.getId(), newSlipNo, transferId);
        }
        if (slipOnly) return correctSlip(transfer, newSlipNo, request.getReason());

        List<StockTransferItem> newItems = resolveHandoverLines(request.getItems(), transfer);
        openMissingRows(newWarehouse, newItems);
        Order order = lockOrderAndStock(transfer.getOrderId(),
                Stream.concat(oldItems.stream(), newItems.stream()).toList(), oldWarehouse, newWarehouse);

        // Açıklama, kalemler yerinde güncellenmeden önce alınıyor; sonrasında eski adetler
        // artık okunamaz.
        String before = describeItems(oldItems);
        String after = describeItems(newItems);
        Map<Long, Integer> freedFromDelivery = unitsDeductedByOrder(oldItems);

        Map<Long, Stock> rows = new LinkedHashMap<>();
        Map<Long, Integer> delta = new LinkedHashMap<>();
        Map<String, Stock> oldStocks = loadSourceStocks(oldWarehouse, oldItems);
        for (StockTransferItem item : oldItems) {
            Stock stock = oldStocks.get(stockKey(item));
            rows.put(stock.getId(), stock);
            // Planın satırı silindiyse rezervesi de gitmiştir; yerine açılan satırdaki rezerve başkasınındır.
            delta.merge(stock.getId(), reserved ? ownReservationOn(stock, item) : item.getQuantity(), Integer::sum);
        }
        Map<String, Stock> newStocks = loadSourceStocks(newWarehouse, newItems);
        Set<String> undecidedLines = request.getItems().stream().filter(line -> line.getStockDecision() == null)
                .map(StockTransferServiceImpl::lineKey).collect(Collectors.toSet());
        Set<Long> undecidedRows = new HashSet<>();
        Map<Long, Integer> recordOnly = new HashMap<>();
        for (StockTransferItem item : newItems) {
            Stock stock = newStocks.get(stockKey(item));
            if (undecidedLines.contains(stockKey(item))) undecidedRows.add(stock.getId());
            recordOnly.merge(stock.getId(), item.getUntouchedQuantity(), Integer::sum);
            // Formdaki seçim yalnızca istektir. Kalemde kalsaydı siparişin tesliminde düşmüş adet iki kez
            // sayılır, düşecek adet eksiye inerdi.
            item.setUntouchedQuantity(0);
            // Satır sabitleniyor: depoda aynı ürünün birden fazla satırı olabilir (emanet),
            // ve tamamlama/iptal yolları stoğu bu kimlikle bulacak.
            item.setStockId(stock.getId());
            rows.put(stock.getId(), stock);
            delta.merge(stock.getId(), -item.getQuantity(), Integer::sum);
        }

        // Karşılaştırma stok satırı üzerinden: eski kalemde satır kimliği boş olabilir,
        // formdan gelen aynı satır ise kimlikle geliyor — ikisi aynı çıkış.
        boolean contentsChanged = warehouseChanged || delta.values().stream().anyMatch(change -> change != 0);
        if (!contentsChanged && !slipChanged) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Kaydedilecek bir değişiklik yok.");
        }
        if (!contentsChanged) {
            refuseRecordOnly(request.getItems());
            return correctSlip(transfer, newSlipNo, request.getReason());
        }

        transfer.setSourceWarehouse(newWarehouse);
        if (slipChanged) writePaperSlip(transfer, newSlipNo);
        // Aynı fişi o anda bir başkası girdiyse kayıt burada, stok oynamadan durur.
        stockTransferRepository.flush();
        List<String> changes = new ArrayList<>();
        if (warehouseChanged) changes.add("Depo: " + oldWarehouse.getName() + " → " + newWarehouse.getName());
        if (slipChanged) changes.add(slipChange(oldSlipNo, newSlipNo));
        if (order != null) {
            // Stok farkından önce: yeni kalemlerin kapattığı pay, yeterlilik kontrolünde
            // siparişe ayrılmış görünmemeli.
            reassignClaim(order, oldItems, oldStocks, newItems, rows, newSlipNo != null)
                    .forEach((stockId, units) -> delta.merge(stockId, units, Integer::sum));
        }
        keepUntouched(oldItems, oldStocks, newItems)
                .forEach((stockId, units) -> delta.merge(stockId, units, Integer::sum));
        if (stockDecisionsApply) {
            applyStockDecisions(transfer, oldItems, oldStocks, newItems, undecidedRows, recordOnly)
                    .forEach((stockId, units) -> delta.merge(stockId, units, Integer::sum));
        }
        keepReleased(oldItems, newItems);
        // Önce geri verilenler: aynı depoda satır değiştiren bir düzeltmede serbest kalan
        // adet, düşülecek olanın yeterlilik kontrolünden önce görünür olmalı.
        delta.forEach((stockId, change) -> {
            if (change > 0) {
                giveBackForHandoverEdit(rows.get(stockId), change, transfer, reserved, request.getReason());
            }
        });
        ShortageApproval.of(request.getAcknowledgedShortages()).require(demandsOfEdit(order, delta, rows));
        delta.forEach((stockId, change) -> {
            if (change < 0) {
                takeForHandoverEdit(rows.get(stockId), -change, transfer, reserved);
            }
        });
        if (!reserved) writeShortages(newItems, rows);

        unitsDeductedByOrder(newItems).forEach((productId, units) ->
                freedFromDelivery.merge(productId, -units, Integer::sum));
        reconcileItems(transfer, newItems);
        transfer.setQuantity(calculateTotalQuantity(newItems));
        transfer.setProduct(newItems.size() == 1 ? newItems.get(0).getProduct() : null);
        StockTransfer saved = stockTransferRepository.save(transfer);
        handReleasedUnits(order, saved, Map.of(), freedFromDelivery);
        if (!reserved) linkedOrders.afterCorrection(saved, "Depo çıkış makbuzu düzeltildi");

        recordHandoverEdit(saved, changes, " | Ürünler: " + before + " → " + after, request.getReason());
        boolean wentBelowZero = !reserved && delta.entrySet().stream()
                .anyMatch(change -> change.getValue() < 0 && rows.get(change.getKey()).getQuantity() < 0);
        if (wentBelowZero) notifyShortage(saved);
        logger.info("Handover contents edited. transferId={}, warehouseChanged={}", saved.getId(), warehouseChanged);

        return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
    }

    /** Yalnızca fiş no: stok, siparişin payı ve kalemin sakladığı eksik yeniden hesaplanmaz. */
    private StockTransfer correctSlip(StockTransfer transfer, String newSlipNo, String reason) {
        String change = slipChange(transfer.getPaperSlipNo(), newSlipNo);
        writePaperSlip(transfer, newSlipNo);
        // Aynı fişi o anda bir başkası girdiyse kayıt burada durur.
        stockTransferRepository.flush();
        recordHandoverEdit(transfer, List.of(change), "", reason);
        return stockTransferRepository.findByIdWithRelations(transfer.getId()).orElse(transfer);
    }

    private static String slipChange(String before, String after) {
        return "Fiş no: " + (before == null ? "-" : before) + " → " + after;
    }

    /**
     * İstekteki kalemler makbuzda yazılı olanlarla aynı mı: ürün, stok satırı ve adet. Satırı silinmiş
     * kalem numarasız durur; form onu normal depoda ürünün oradaki satırıyla gönderir. Emanet depoda
     * bu aynı kalem sayılmaz, oradaki satır başka bir müşterinindir.
     */
    private static boolean sameLines(Warehouse warehouse, List<StockTransferItem> written,
                                     List<ServiceHandoverRequest.Item> requested) {
        Map<ProductRow, Integer> difference = new HashMap<>();
        written.forEach(item -> difference.merge(
                new ProductRow(item.getProduct().getId(), item.getStockId()), item.getQuantity(), Integer::sum));
        for (ServiceHandoverRequest.Item line : requested) {
            ProductRow row = new ProductRow(line.getProductId(), line.getStockId());
            if (!difference.containsKey(row) && !isConsignment(warehouse)) {
                row = new ProductRow(line.getProductId(), null);
            }
            difference.merge(row, -line.getQuantity(), Integer::sum);
        }
        return difference.values().stream().allMatch(units -> units == 0);
    }

    /** Düzeltmenin denetim kaydı ile yönetici bildirimi; kalemler yalnızca denetim kaydına yazılır. */
    private void recordHandoverEdit(StockTransfer transfer, List<String> changes, String productChange,
                                    String reason) {
        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_UPDATE, DomainEntityType.StockTransfer.name(),
                transfer.getId(), username,
                "Depo çıkışı düzenlendi" + changes.stream().map(change -> " | " + change).collect(Collectors.joining())
                        + productChange + " | Sebep: " + reason.trim(),
                buildTransferMetadata(transfer));
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_UPDATED_TITLE,
                String.format("Kullanıcı %s, #%d numaralı depo çıkışının içeriğini düzenledi. %sSebep: %s",
                        username, transfer.getId(),
                        changes.stream().map(change -> change + ". ").collect(Collectors.joining()), reason.trim()),
                transfer));
    }

    /** Yalnızca satırdan daha fazla çıkan adet sorulur; makbuzda zaten yazılı olan çıkmıştır. */
    private List<Demand> demandsOfEdit(Order order, Map<Long, Integer> delta, Map<Long, Stock> rows) {
        Set<Long> counted = new HashSet<>();
        return delta.entrySet().stream().filter(change -> change.getValue() < 0).map(change -> {
            Stock row = rows.get(change.getKey());
            return new Demand(row, -change.getValue(), orderClaimOnce(order, row.getProduct().getId(), row, counted));
        }).toList();
    }

    /**
     * Kalemlerin stoğu sıfırın altına ittiği adedi satırların şimdiki hâline göre yazar. Aynı satırdan
     * çıkan kalemler eksiği paylaşır, iki kez saymaz.
     */
    private static void writeShortages(List<StockTransferItem> items, Map<Long, Stock> rows) {
        Map<Long, Integer> belowZero = new HashMap<>();
        rows.forEach((stockId, row) -> belowZero.put(stockId, Math.max(0, -row.getQuantity())));
        for (StockTransferItem item : items) {
            item.setShortageQuantity(takeUpTo(item.deductedHere(), belowZero, item.getStockId()));
        }
    }

    private void notifyShortage(StockTransfer transfer) {
        if (ShortageNotice.unitsBelowZero(getTransferItemsOrFallback(transfer)) == 0) return;
        DeliveryReceiptDto receipt = deliveryReceiptService.findByTransfer(transfer.getId());
        ShortageNotice.of(transfer, receipt == null ? null : receipt.getReceiptNo())
                .ifPresent(notificationService::create);
    }

    private record ProductRow(Long productId, Long stockId) {}

    /**
     * Payı eski kalemlerden yeni kalemlere geçirir.
     *
     * <p>Aynı satırda kalan adedin payına dokunulmaz; yalnızca eksilen açılır, artan kapatılır.
     * Hepsi açılıp yeniden kapatılsaydı artık mal beklemeyen siparişte pay geri gelmezdi.</p>
     *
     * <p>Kalem önce kendi kapattığı payla, sonra üzerinde zaten yazılı olan, siparişin kendi
     * tesliminde düşmüş adetle dolar. O adet de önce kendi satırında kalır; ürünün iki satırı varken
     * yalnızca kalemlerin sırası değişince stok bir satırdan öbürüne kayardı. Siparişin açık payı
     * ancak bundan sonra kapanır: önce
     * kapansaydı adedi değişmeyen bir düzeltme, geri gelip yeniden ayrılmış malı ikinci kez
     * düşerdi. Artanı siparişe ait değildir. Azaltırken bu yüzden önce fazla adet stoğa döner,
     * sonra siparişin düşürdüğü adet stok oynamadan silinir, en son pay açılır.</p>
     *
     * <p>Sınırlar pay açılmadan önce okunur: makbuzun kendi payı açıldıktan sonra, yoldaki bir
     * sevkiyata söz verilmiş gibi görünebilir.</p>
     *
     * @return stok satırı başına, siparişin kendi tesliminde düşen adedin kalem farkına düzeltmesi
     */
    private Map<Long, Integer> reassignClaim(Order order, List<StockTransferItem> oldItems,
                                             Map<String, Stock> oldStocks, List<StockTransferItem> newItems,
                                             Map<Long, Stock> rows, boolean fromPaperSlip) {
        Map<Long, Integer> claimable = unclaimedUnits(order, newItems);
        Map<Long, Integer> raisedDeducted = raisedUnitsDeductedByOrder(order, oldItems, newItems);
        Map<Long, Integer> writtenDeducted = new HashMap<>();
        Map<Long, Integer> reopened = new HashMap<>();
        Map<Long, Integer> correction = new HashMap<>();
        Map<ProductRow, Integer> closedBefore = new LinkedHashMap<>();
        Map<ProductRow, Integer> deductedBefore = new HashMap<>();
        for (StockTransferItem item : oldItems) {
            Long productId = item.getProduct().getId();
            Long stockId = oldStocks.get(stockKey(item)).getId();
            ProductRow row = new ProductRow(productId, stockId);
            closedBefore.merge(row, item.closedShare(), Integer::sum);
            deductedBefore.merge(row, item.getDeductedByOrder(), Integer::sum);
            correction.merge(stockId, -item.getDeductedByOrder(), Integer::sum);
        }
        List<Integer> keptByLine = new ArrayList<>();
        List<Integer> deductedOnRowByLine = new ArrayList<>();
        for (StockTransferItem item : newItems) {
            ProductRow row = new ProductRow(item.getProduct().getId(), item.getStockId());
            int kept = takeUpTo(item.getQuantity(), closedBefore, row);
            keptByLine.add(kept);
            deductedOnRowByLine.add(takeUpTo(item.getQuantity() - kept, deductedBefore, row));
        }
        deductedBefore.forEach((row, units) -> writtenDeducted.merge(row.productId(), units, Integer::sum));
        closedBefore.forEach((row, units) -> {
            if (units <= 0) return;
            orderAllocations.restore(order, row.productId(), rows.get(row.stockId()), units);
            reopened.merge(row.productId(), units, Integer::sum);
        });
        for (int i = 0; i < newItems.size(); i++) {
            StockTransferItem item = newItems.get(i);
            Long productId = item.getProduct().getId();
            int kept = keptByLine.get(i);
            int deductedByOrder = deductedOnRowByLine.get(i);
            int left = item.getQuantity() - kept - deductedByOrder;
            // Satır ya da depo değiştirdiği için açılan kendi payı, yeni satırda yeniden kapanır.
            int moved = takeUpTo(left, reopened, productId);
            left -= moved;
            int movedDeducted = takeUpTo(left, writtenDeducted, productId);
            deductedByOrder += movedDeducted;
            left -= movedDeducted;
            if (fromPaperSlip) {
                // Fiş geçmişteki çıkışı anlatır; eklenen adet de önce o teslimle eşleşir.
                int delivered = takeUpTo(left, raisedDeducted, productId);
                deductedByOrder += delivered;
                left -= delivered;
            }
            int fromOpenShare = takeUpTo(left, claimable, productId);
            left -= fromOpenShare;
            deductedByOrder += takeUpTo(left, raisedDeducted, productId);
            int closed = orderAllocations.consume(order, productId, rows.get(item.getStockId()),
                    moved + fromOpenShare);
            item.setOrderQuantity(kept + closed + deductedByOrder);
            item.setDeductedByOrder(deductedByOrder);
            correction.merge(item.getStockId(), deductedByOrder, Integer::sum);
        }
        return correction;
    }

    /**
     * Stoktan düşülmeden yazılmış adedi, satırı değişmeyen kaleme geçirir. Satırdan bu makbuzla hiç mal
     * düşmemişse kalem yeni adediyle de yalnızca makbuzda kalır; bir kısmı düşmüşse fark düşen kısma
     * işler. Deposu ya da ürünü değişen kalem sıradan maldır ve düşer.
     *
     * <p>{@link #reassignClaim} sonrasında çağrılır: siparişin tesliminde düşmüş adet bilinmelidir.</p>
     *
     * @return stok satırı başına, stoğa dokunmayan adedin kalem farkına düzeltmesi
     */
    private Map<Long, Integer> keepUntouched(List<StockTransferItem> oldItems, Map<String, Stock> oldStocks,
                                             List<StockTransferItem> newItems) {
        Map<ProductRow, Integer> untouched = new HashMap<>();
        Map<ProductRow, Integer> deducted = new HashMap<>();
        Map<Long, Integer> correction = new HashMap<>();
        for (StockTransferItem item : oldItems) {
            Long stockId = oldStocks.get(stockKey(item)).getId();
            ProductRow row = new ProductRow(item.getProduct().getId(), stockId);
            untouched.merge(row, item.getUntouchedQuantity(), Integer::sum);
            deducted.merge(row, item.deductedHere(), Integer::sum);
            correction.merge(stockId, -item.getUntouchedQuantity(), Integer::sum);
        }
        Set<ProductRow> recordOnly = untouched.keySet().stream()
                .filter(row -> untouched.get(row) > 0 && deducted.get(row) == 0).collect(Collectors.toSet());
        for (StockTransferItem item : newItems) {
            ProductRow row = new ProductRow(item.getProduct().getId(), item.getStockId());
            int units = recordOnly.contains(row)
                    ? item.deductedHere() : takeUpTo(item.deductedHere(), untouched, row);
            item.setUntouchedQuantity(units);
            correction.merge(item.getStockId(), units, Integer::sum);
        }
        return correction;
    }

    /**
     * Siparişin iadeyle kapanırken bıraktığı adedi yeni kalemlere geçirir. Azaltılan kalemde, siparişin
     * payı gibi en son o eksilir. Seçimler ve siparişle eşleşen adet belli olduktan sonra çağrılır.
     */
    private static void keepReleased(List<StockTransferItem> oldItems, List<StockTransferItem> newItems) {
        Map<Long, Integer> released = new HashMap<>();
        oldItems.forEach(item -> released.merge(item.getProduct().getId(), item.getReleasedByOrder(), Integer::sum));
        newItems.forEach(item -> item.setReleasedByOrder(takeUpTo(
                item.getQuantity() - item.getOrderQuantity(), released, item.getProduct().getId())));
    }

    /**
     * Fişin makbuzuna düzeltmede eklenen adet için, yeni fişteki seçimin aynısını ister ve uygular.
     * İstenmeseydi fişte unutulup sonradan eklenen mal, stoğu bu arada elle düzeltilmişse ikinci kez
     * düşerdi. Eklenen adet satır başına, bu makbuzla stoktan düşen adedin artışıdır; daha önce girilmiş
     * adet sorulmaz ve ilk seçimini korur. Bir kısmı yalnızca makbuza yazılmış satırda seçim zaten
     * yapılmıştır, söylenmedikçe artan kısım düşer.
     *
     * <p>{@link #keepUntouched} sonrasında çağrılır.</p>
     *
     * @param undecidedRows formda seçimi boş gelen stok satırları
     * @param recordOnly    stok satırı başına, "yalnızca makbuza yaz" seçilmiş kalemlerin adedi
     * @return stok satırı başına, stoğa dokunmayacak yeni adet
     */
    private Map<Long, Integer> applyStockDecisions(StockTransfer slip, List<StockTransferItem> oldItems,
                                                   Map<String, Stock> oldStocks, List<StockTransferItem> newItems,
                                                   Set<Long> undecidedRows, Map<Long, Integer> recordOnly) {
        Map<ProductRow, Integer> written = new HashMap<>();
        Map<ProductRow, Integer> deducted = new HashMap<>();
        Map<ProductRow, Product> products = new LinkedHashMap<>();
        Set<ProductRow> partlyRecorded = new HashSet<>();
        for (StockTransferItem item : newItems) {
            ProductRow row = new ProductRow(item.getProduct().getId(), item.getStockId());
            products.putIfAbsent(row, item.getProduct());
            written.merge(row, item.getQuantity(), Integer::sum);
            deducted.merge(row, item.deductedHere(), Integer::sum);
        }
        for (StockTransferItem item : oldItems) {
            ProductRow row = new ProductRow(item.getProduct().getId(), oldStocks.get(stockKey(item)).getId());
            written.merge(row, -item.getQuantity(), Integer::sum);
            deducted.merge(row, -item.deductedHere(), Integer::sum);
            if (item.getUntouchedQuantity() > 0) partlyRecorded.add(row);
        }
        List<SlipChoice> choices = new ArrayList<>();
        Map<Long, Integer> toRecord = new HashMap<>();
        products.forEach((row, product) -> {
            int chosen = recordOnly.getOrDefault(row.stockId(), 0);
            if (chosen > 0 && written.get(row) <= 0) {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        BusinessMessages.RECORD_ONLY_NEEDS_NEW_UNITS);
            }
            int added = deducted.get(row);
            if (added <= 0) return;
            choices.add(new SlipChoice(product,
                    undecidedRows.contains(row.stockId()) && !partlyRecorded.contains(row), chosen > 0));
            toRecord.put(row.stockId(), Math.min(chosen, added));
        });
        requireChoices(slip, choices);

        Map<Long, Integer> correction = Map.copyOf(toRecord);
        for (StockTransferItem item : newItems) {
            item.setUntouchedQuantity(item.getUntouchedQuantity()
                    + takeUpTo(item.deductedHere(), toRecord, item.getStockId()));
        }
        return correction;
    }

    /** Havuzdan en çok {@code wanted} adet alır; alınanı havuzdan düşer. */
    private static <K> int takeUpTo(int wanted, Map<K, Integer> pool, K key) {
        int taken = Math.min(wanted, pool.getOrDefault(key, 0));
        pool.merge(key, -taken, Integer::sum);
        return taken;
    }

    /**
     * Ürün başına, makbuza eklenen adetten siparişin kendi tesliminde stoktan düşmüş olanı: kalanı
     * panelden teslim edilen siparişin makbuzu artırılınca aynı mal yazılıyordur. Makbuzda zaten
     * yazılı adet kendi çıkışında düştüğü için sayılmaz.
     */
    private Map<Long, Integer> raisedUnitsDeductedByOrder(Order order, List<StockTransferItem> oldItems,
                                                          List<StockTransferItem> newItems) {
        Map<Long, Integer> raised = new HashMap<>();
        newItems.forEach(item -> raised.merge(item.getProduct().getId(), item.getQuantity(), Integer::sum));
        oldItems.forEach(item -> raised.merge(item.getProduct().getId(), -item.getQuantity(), Integer::sum));
        raised.replaceAll((productId, units) -> units <= 0 ? 0
                : Math.min(units, orderAllocations.deliveredWithoutAnyShipment(order.getId(), productId)));
        return raised;
    }

    /** Fiş no dahil her düzeltmenin önkoşulları. */
    private void requireEditableHandover(StockTransfer transfer, LocalDateTime expectedUpdatedAt) {
        if (transfer.getTransferType() != TransferType.CUSTOMER_DELIVERY) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Yalnızca depo çıkış makbuzlarının içeriği düzenlenebilir.");
        }
        if (transfer.getStatus() == TransferStatus.CANCELLED) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "İptal edilmiş bir çıkış düzenlenemez.");
        }
        if (transfer.getStatus() != TransferStatus.COMPLETED
                && transfer.getStatus() != TransferStatus.IN_TRANSIT) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu çıkış henüz stoktan düşülmemiş; sevkiyat formundan düzenleyin.");
        }
        if (expectedUpdatedAt != null && transfer.getUpdatedAt() != null
                && !transfer.getUpdatedAt().withNano(0).equals(expectedUpdatedAt.withNano(0))) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu çıkış siz formu açtıktan sonra başka biri tarafından değiştirildi. "
                            + "Kaydı yenileyip tekrar deneyin.");
        }
    }

    /**
     * Kalem ya da depo değişikliğinin önkoşulları. Her biri, farkın kimsenin defterini bozmadan
     * hesaplanamadığı bir durum.
     */
    private void requireEditableLines(StockTransfer transfer) {
        if (transfer.getReturnedQuantity() != null && transfer.getReturnedQuantity() > 0) {
            // İade, kalem başına geri gelen adedi tutuyor. Kalem değişirse o adetlerin
            // hangi satıra ait olduğu belirsizleşir.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu çıkış için iade kaydı var; kalemleri artık değiştirilemez. "
                            + "Eksik/fazla ürünü iade ya da yeni bir çıkışla düzeltin.");
        }
        boolean orderHoldsPart = transfer.getOrderId() != null
                || getTransferItemsOrFallback(transfer).stream().anyMatch(item -> item.getOrderQuantity() > 0);
        if (transfer.getStatus() == TransferStatus.IN_TRANSIT && orderHoldsPart) {
            // Rezervasyonun bir kısmı siparişe ait. Kalem ya da depo değişirse o pay eski
            // satırda sahipsiz kalır ve hiçbir yol onu bir daha serbest bırakmaz.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Siparişe bağlı planlı çıkışın kalemleri değiştirilemez. Çıkışı iptal edip "
                            + "siparişten yeniden oluşturun.");
        }
    }

    /**
     * İstek satırlarını kalemlere çevirir; aynı stok satırı iki kez geldiyse birleştirir. "Yalnızca
     * makbuza yaz" seçilen adet kaleme yazılır, ne kadarının geçerli olduğu sonra belirlenir.
     */
    private List<StockTransferItem> resolveHandoverLines(List<ServiceHandoverRequest.Item> lines,
                                                         StockTransfer transfer) {
        Map<String, StockTransferItem> merged = new LinkedHashMap<>();
        for (ServiceHandoverRequest.Item line : lines) {
            Product product = findProductOrThrow(line.getProductId());
            int recordOnly = line.getStockDecision() == SlipStockDecision.RECORD_ONLY ? line.getQuantity() : 0;
            StockTransferItem existing = merged.get(lineKey(line));
            if (existing != null) {
                existing.setQuantity(existing.getQuantity() + line.getQuantity());
                existing.setUntouchedQuantity(existing.getUntouchedQuantity() + recordOnly);
                continue;
            }
            StockTransferItem item = new StockTransferItem();
            item.setTransfer(transfer);
            item.setProduct(product);
            item.setStockId(line.getStockId());
            item.setQuantity(line.getQuantity());
            item.setUntouchedQuantity(recordOnly);
            merged.put(lineKey(line), item);
        }
        return new ArrayList<>(merged.values());
    }

    /** Formdaki satırın, satırı sabitlenmemiş kaleminkiyle ({@link #stockKey}) aynı anahtarı. */
    private static String lineKey(ServiceHandoverRequest.Item line) {
        return line.getStockId() != null ? "S" + line.getStockId() : "P" + line.getProductId();
    }

    private void giveBackForHandoverEdit(Stock stock, int quantity, StockTransfer transfer,
                                         boolean reserved, String reason) {
        if (reserved) {
            releaseReservedStock(stock, quantity);
            return;
        }
        stock.setQuantity(stock.getQuantity() + quantity);
        Stock saved = stockRepository.save(stock);
        Product product = saved.getProduct();
        Warehouse warehouse = saved.getWarehouse();
        auditService.log(AuditAction.STOCK_ADD, DomainEntityType.Stock.name(), saved.getId(),
                CurrentUser.usernameOrSystem(),
                String.format("Depo çıkışı düzeltmesiyle stoğa geri eklendi: +%d adet → Yeni=%d | "
                                + "Transfer #%d | Sebep=%s | Depo=%s, Ürün=%s",
                        quantity, saved.getQuantity(), transfer.getId(), reason.trim(),
                        warehouse != null ? warehouse.getName() : "N/A",
                        product != null ? product.getName() : "N/A"),
                AuditMetadata.builder()
                        .warehouseId(warehouse != null ? warehouse.getId() : null)
                        .warehouseName(warehouse != null ? warehouse.getName() : null)
                        .productId(product != null ? product.getId() : null)
                        .productName(product != null ? product.getName() : null)
                        .productSku(product != null ? product.getSku() : null)
                        .quantity(quantity)
                        .transferId(transfer.getId())
                        .build());
    }

    private void takeForHandoverEdit(Stock stock, int quantity, StockTransfer transfer, boolean reserved) {
        if (reserved) {
            reserveStockForTransfer(stock, quantity, transfer);
        } else {
            deductStockDirectly(stock, quantity, transfer);
        }
    }

    /**
     * Kalemleri yerinde günceller, silip yeniden yazmaz: kaleme bağlı ürün fotoğrafı ve
     * kalem kimliği, adedi değişen satırda korunmalı. Önce aynı stok satırı, yoksa aynı ürün
     * eşleştiriliyor — depo değişince satır kimliği değişir ama ürün aynı kalır.
     */
    private void reconcileItems(StockTransfer transfer, List<StockTransferItem> newItems) {
        if (transfer.getItems() == null || transfer.getItems().isEmpty()) {
            transfer.setItems(newItems);
            return;
        }
        List<StockTransferItem> unmatched = new ArrayList<>(transfer.getItems());
        List<StockTransferItem> result = new ArrayList<>();
        for (StockTransferItem wanted : newItems) {
            StockTransferItem match = unmatched.stream()
                    .filter(existing -> Objects.equals(existing.getStockId(), wanted.getStockId()))
                    .findFirst()
                    .or(() -> unmatched.stream()
                            .filter(existing -> Objects.equals(existing.getProduct().getId(),
                                    wanted.getProduct().getId()))
                            .findFirst())
                    .orElse(null);
            if (match == null) {
                result.add(wanted);
                continue;
            }
            unmatched.removeIf(existing -> existing == match);
            match.setProduct(wanted.getProduct());
            match.setStockId(wanted.getStockId());
            match.setQuantity(wanted.getQuantity());
            match.setOrderQuantity(wanted.getOrderQuantity());
            match.setDeductedByOrder(wanted.getDeductedByOrder());
            match.setReleasedByOrder(wanted.getReleasedByOrder());
            match.setUntouchedQuantity(wanted.getUntouchedQuantity());
            match.setShortageQuantity(wanted.getShortageQuantity());
            result.add(match);
        }
        // Kimlik karşılaştırması bilerek: Lombok'un equals'ı kalem → sevkiyat → kalemler
        // üzerinden kendi kuyruğunu kovalıyor.
        transfer.getItems().removeIf(existing -> unmatched.stream().anyMatch(gone -> gone == existing));
        for (StockTransferItem item : result) {
            if (transfer.getItems().stream().noneMatch(existing -> existing == item)) {
                transfer.addItem(item);
            }
        }
    }

    @Override
    public TransferReturnDto recordReturn(Long transferId, TransferReturnRequest request) {
        if (!isCurrentUserAdmin()) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                    "İade kaydı yalnızca yönetici tarafından girilebilir.");
        }
        StockTransfer transfer = lockTransferOrThrow(transferId);

        if (transfer.getStatus() != TransferStatus.COMPLETED) {
            // Nothing has left the warehouse yet on a PENDING or IN_TRANSIT shipment, so
            // there is nothing to bring back — cancelling it is the right move and already
            // releases whatever was reserved.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Yalnızca tamamlanmış sevkiyatlar için iade kaydedilebilir. "
                            + "Henüz tamamlanmamış sevkiyatı iptal edin.");
        }
        if (transfer.getTransferType() != TransferType.CUSTOMER_DELIVERY) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Depolar arası transferin iadesi ters yönde bir transferdir; iade kaydı "
                            + "müşteri sevkiyatları içindir.");
        }
        boolean orderLinked = transfer.getOrderId() != null;
        TransferReturnOrderOutcome outcome = request.getOrderOutcome();
        if (orderLinked) {
            if (outcome == null) {
                // An order-linked shipment has usually moved its order to SHIPPED or DELIVERED, and
                // that is now untrue. Restocking without saying what became of the order would leave a
                // delivered order whose goods are back on our shelves — the caller has to
                // choose, because a failed delivery attempt and a dead order are identical in
                // the warehouse and opposite in the order book.
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        "Bu sevkiyat " + transfer.getOrderNumber() + " siparişine bağlı. "
                                + "Siparişin ne olacağını da belirtmelisiniz.");
            }
            requireNoSettledStorefrontReturn(transfer);
        } else if (outcome != null) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Siparişe bağlı olmayan sevkiyatta sipariş kararı verilemez.");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime returnedAt = request.getReturnedAt() != null ? request.getReturnedAt() : now;
        if (returnedAt.isAfter(now.plusMinutes(5))) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "İade tarihi ileri bir tarih olamaz.");
        }
        if (transfer.getCompletedDate() != null && returnedAt.isBefore(transfer.getCompletedDate())) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "İade tarihi sevkiyatın çıkış tarihinden önce olamaz.");
        }

        List<StockTransferItem> shippedItems = transfer.getItems();
        if (shippedItems == null || shippedItems.isEmpty()) {
            // Transfers predating the multi-item model carry a single product on the header
            // and have no line rows to return against.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu sevkiyatın kalem kaydı bulunmuyor; iade kaydedilemiyor.");
        }
        Map<Long, StockTransferItem> itemsById = shippedItems.stream()
                .filter(item -> item.getId() != null)
                .collect(Collectors.toMap(StockTransferItem::getId, item -> item, (a, b) -> a));

        // The same line may arrive twice in one request; fold them together before checking
        // the limit, otherwise two halves could each pass and together exceed what went out.
        Map<Long, Integer> requested = new LinkedHashMap<>();
        for (TransferReturnRequest.Item line : request.getItems()) {
            if (line.getQuantity() == null || line.getQuantity() < 1) {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        "İade adedi en az 1 olmalıdır.");
            }
            requested.merge(line.getTransferItemId(), line.getQuantity(), Integer::sum);
        }

        List<StockTransferItem> affected = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : requested.entrySet()) {
            StockTransferItem item = itemsById.get(entry.getKey());
            if (item == null) {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        "İade edilmek istenen kalem bu sevkiyata ait değil.");
            }
            int alreadyReturned = item.getReturnedQuantity() == null ? 0 : item.getReturnedQuantity();
            int remaining = item.getQuantity() - alreadyReturned;
            if (entry.getValue() > remaining) {
                String productName = item.getProduct() != null ? item.getProduct().getName() : "Ürün";
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        String.format("%s için iade edilebilecek en fazla adet: %d.",
                                productName, remaining));
            }
            affected.add(item);
        }

        // Every check happens before anything moves. The order-level decision used to be
        // validated after the stock had already gone back on the shelf, which only looked
        // harmless because the surrounding transaction rolled it back — a rejected request
        // must not depend on rollback to leave the warehouse untouched.
        int total = requested.values().stream().mapToInt(Integer::intValue).sum();
        int shipped = transfer.getQuantity() == null ? 0 : transfer.getQuantity();
        int returnedAfter =
                (transfer.getReturnedQuantity() == null ? 0 : transfer.getReturnedQuantity()) + total;
        if (outcome == TransferReturnOrderOutcome.RETURN_ORDER) {
            requireOrderFullyBack(transfer, returnedAfter >= shipped);
        }

        Order order = lockOrderAndStock(transfer.getOrderId(), affected, transfer.getSourceWarehouse());
        Map<String, Stock> sourceStocks = loadRemainingSourceStocks(transfer, affected);

        TransferReturn transferReturn = new TransferReturn();
        transferReturn.setTransfer(transfer);
        transferReturn.setReturnedAt(returnedAt);
        transferReturn.setReason(request.getReason());
        transferReturn.setNote(trimToNull(request.getNote()));
        transferReturn.setOrderOutcome(outcome);
        transferReturn.setRecordedBy(CurrentUser.usernameOrSystem());

        boolean restoreReservation = outcome == TransferReturnOrderOutcome.KEEP_ORDER && order != null;

        for (StockTransferItem item : affected) {
            int quantity = requested.get(item.getId());
            // The row may have been deleted since the goods left; they are back all the same.
            Stock stock = sourceStocks.computeIfAbsent(stockKey(item), key ->
                    returnRows.findOrOpen(item.getProduct(), transfer.getSourceWarehouse(),
                            transfer.getCustomerFullName(), transfer.getCustomerPhone()));

            // The goods are physically back on the shelf, so the count goes back up — even
            // when they came back damaged. Writing them off is a separate, deliberate stock
            // removal; skipping the restock here would leave goods on the floor that the system
            // says do not exist.
            stock.setQuantity(stock.getQuantity() + quantity);

            // Completing the shipment consumed the order's reservation on these units. If the
            // order is still alive they have to go back to being spoken for, or the next
            // customer can buy goods already promised to this one. When the order is being
            // returned there is nothing waiting on them and they come back free.
            //
            // Only the units the order's share covered go back to it, and they come back first.
            // What earlier partial returns already put back is subtracted, or a line shipped
            // above its share would over-restore on the second return.
            int alreadyReturned = returnedQuantityOf(item);
            int restoreNow = Math.min(alreadyReturned + quantity, item.getOrderQuantity())
                    - Math.min(alreadyReturned, item.getOrderQuantity());
            int reservedBefore = stock.getReservedQuantity() == null ? 0 : stock.getReservedQuantity();
            if (restoreReservation && restoreNow > 0) {
                orderAllocations.restore(order, item.getProduct().getId(), stock, restoreNow);
            } else if (order != null && restoreNow > 0) {
                orderAllocations.settleReturned(order, item.getProduct().getId(), stock, restoreNow);
            }
            Stock saved = stockRepository.save(stock);
            logStockReturnForTransfer(saved, quantity, transfer, transferReturn,
                    (saved.getReservedQuantity() == null ? 0 : saved.getReservedQuantity()) - reservedBefore);

            item.setReturnedQuantity(alreadyReturned + quantity);

            TransferReturnItem returnItem = new TransferReturnItem();
            returnItem.setTransferItem(item);
            returnItem.setProductId(item.getProduct() != null ? item.getProduct().getId() : null);
            returnItem.setQuantity(quantity);
            transferReturn.addItem(returnItem);
        }
        transferReturn.setTotalQuantity(total);

        transfer.setReturnedQuantity(returnedAfter);
        if (restoreReservation) {
            handReleasedUnits(order, transfer, Map.of(), Map.of());
        }
        stockTransferRepository.save(transfer);
        TransferReturn savedReturn = transferReturnRepository.save(transferReturn);

        if (outcome == TransferReturnOrderOutcome.RETURN_ORDER) {
            // Walks DELIVERED → RETURN_REQUESTED → RETURNED through the state machine, leaving
            // a history entry for each step. Refunding is deliberately not automatic: money
            // leaving the company is its own decision, and RETURNED → REFUNDED is where it is
            // made. Units that never left are not waited for any more either.
            if (order != null) orderAllocations.releaseRemaining(order, "iade");
            linkedOrders.afterFullReturn(transfer,
                    String.format("Sevkiyat #%d iadesi: %d adet depoya geri alındı (%s)",
                            transfer.getId(), total, request.getReason()));
        } else if (outcome == TransferReturnOrderOutcome.KEEP_ORDER) {
            // The status does not move — the order is still to be delivered — but the attempt
            // has to be visible on the order, or its history shows a delivery that silently
            // came undone.
            noteOnLinkedOrder(transfer,
                    String.format("Sevkiyat #%d iadesi: %d adet depoya geri alındı (%s). "
                                    + "Sipariş açık, yeniden gönderilecek.",
                            transfer.getId(), total, request.getReason()));
        }

        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_RETURN, DomainEntityType.StockTransfer.name(),
                transfer.getId(), username,
                String.format("Sevkiyat iadesi alındı: %d adet (%s) | %s | Sebep=%s%s",
                        total, describeReturnItems(transferReturn), describeRoute(transfer),
                        request.getReason(),
                        outcome == null ? "" : " | Sipariş=" + outcome),
                buildTransferMetadata(transfer));
        notificationService.create(buildTransferNotification(
                "Sevkiyat iadesi alındı",
                String.format("#%d numaralı sevkiyattan %d adet ürün depoya geri alındı (%s).",
                        transfer.getId(), total, request.getReason()),
                transfer));
        logger.info("Recorded return of {} units for transfer id: {}", total, transfer.getId());

        return toReturnDto(savedReturn);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TransferReturnDto> getReturns(Long transferId) {
        return transferReturnRepository.findByTransferId(transferId).stream()
                .map(this::toReturnDto)
                .toList();
    }

    /**
     * Refuses a return when the storefront flow has already taken these goods back in.
     *
     * <p>{@code ReturnRequestServiceImpl.markReceived} restocks on its own. If a customer
     * return for this order has reached that point, recording a shipment return too would add
     * the same units twice — and nothing downstream would notice, because both writes look
     * perfectly ordinary on their own.</p>
     */
    private void requireNoSettledStorefrontReturn(StockTransfer transfer) {
        List<com.warehouse.entity.ReturnRequest> settled =
                returnRequestRepository.findByOrderIdAndStatusIn(transfer.getOrderId(),
                        List.of(com.warehouse.enums.ReturnStatus.RECEIVED,
                                com.warehouse.enums.ReturnStatus.REFUND_PROCESSING,
                                com.warehouse.enums.ReturnStatus.REFUNDED));
        if (!settled.isEmpty()) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu siparişin e-ticaret iadesi (" + settled.get(0).getReturnNumber()
                            + ") zaten teslim alınmış ve ürünler stoğa eklenmiş. "
                            + "Aynı mal ikinci kez iade edilemez.");
        }
    }

    /**
     * Guards the order-level {@code RETURNED} decision.
     *
     * <p>Marking an order returned is a claim about the whole order, so it only holds when
     * nothing is still out: this shipment fully back, and no other live shipment on the same
     * order carrying goods that never came home.</p>
     */
    private void requireOrderFullyBack(StockTransfer transfer, boolean thisShipmentFullyBack) {
        if (!thisShipmentFullyBack) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Sipariş iade edildi olarak işaretlenemez: bu sevkiyatın tamamı geri "
                            + "gelmedi. Kısmi iadede siparişi açık bırakın.");
        }
        for (StockTransfer other : stockTransferRepository.findByOrderId(transfer.getOrderId())) {
            if (Objects.equals(other.getId(), transfer.getId())) continue;
            if (other.getStatus() == TransferStatus.CANCELLED) continue;
            int otherShipped = other.getQuantity() == null ? 0 : other.getQuantity();
            int otherReturned = other.getReturnedQuantity() == null ? 0 : other.getReturnedQuantity();
            if (otherReturned < otherShipped) {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        String.format("Sipariş iade edildi olarak işaretlenemez: #%d numaralı "
                                        + "sevkiyatın %d adedi hâlâ dışarıda.",
                                other.getId(), otherShipped - otherReturned));
            }
        }
    }

    /** Writes a history line on the linked order without moving its status. */
    private void noteOnLinkedOrder(StockTransfer transfer, String note) {
        if (transfer.getOrderId() == null) return;
        orderRepository.findById(transfer.getOrderId()).ifPresent(order ->
                orderStatusHistoryRepository.save(com.warehouse.util.OrderStatusHistoryFactory.create(
                        order, order.getStatus(), order.getStatus(),
                        CurrentUser.usernameOrSystem(), OrderAllocationService.SHIPMENT_SOURCE, note)));
    }

    private TransferReturnDto toReturnDto(TransferReturn source) {
        List<TransferReturnDto.Line> lines = new ArrayList<>();
        for (TransferReturnItem item : source.getItems()) {
            Product product = item.getTransferItem() != null ? item.getTransferItem().getProduct() : null;
            lines.add(TransferReturnDto.Line.builder()
                    .transferItemId(item.getTransferItem() != null ? item.getTransferItem().getId() : null)
                    .productId(item.getProductId())
                    .productName(product != null ? product.getName() : null)
                    .productSku(product != null ? product.getSku() : null)
                    .quantity(item.getQuantity())
                    .build());
        }
        return TransferReturnDto.builder()
                .id(source.getId())
                .transferId(source.getTransfer() != null ? source.getTransfer().getId() : null)
                .returnedAt(source.getReturnedAt())
                .reason(source.getReason())
                .note(source.getNote())
                .orderOutcome(source.getOrderOutcome())
                .totalQuantity(source.getTotalQuantity())
                .recordedBy(source.getRecordedBy())
                .createdAt(source.getCreatedAt())
                .items(lines)
                .build();
    }

    private String describeReturnItems(TransferReturn source) {
        return source.getItems().stream()
                .map(item -> {
                    Product product = item.getTransferItem() != null
                            ? item.getTransferItem().getProduct() : null;
                    return (product != null ? product.getName() : "Ürün") + " x" + item.getQuantity();
                })
                .collect(Collectors.joining(", "));
    }

    /**
     * Mirrors {@code logStockRemovalForTransfer} so a shipment and its return read as one
     * pair in the movement history. A return that logged nothing would look like stock
     * appearing out of nowhere.
     */
    private void logStockReturnForTransfer(Stock stock, Integer quantity, StockTransfer transfer,
                                           TransferReturn transferReturn, int reReserved) {
        String username = CurrentUser.usernameOrSystem();
        Warehouse warehouse = stock.getWarehouse();
        Product product = stock.getProduct();

        AuditMetadata metadata = AuditMetadata.builder()
                .warehouseId(warehouse != null ? warehouse.getId() : null)
                .warehouseName(warehouse != null ? warehouse.getName() : null)
                .productId(product != null ? product.getId() : null)
                .productName(product != null ? product.getName() : null)
                .productSku(product != null ? product.getSku() : null)
                .quantity(quantity)
                .customerName(transfer.getCustomerFullName())
                .customerPhone(transfer.getCustomerPhone())
                .transferId(transfer.getId())
                .build();

        String detailsMessage = String.format(
                "Sevkiyat iadesiyle stok artırıldı: +%s adet → Yeni=%s%s | Transfer #%d | "
                        + "Sebep=%s | Depo=%s, Ürün=%s",
                quantity, stock.getQuantity(),
                reReserved > 0 ? String.format(" (%d adet sipariş için yeniden rezerve edildi)",
                        reReserved) : "",
                transfer.getId(), transferReturn.getReason(),
                warehouse != null ? warehouse.getName() : "N/A",
                product != null ? product.getName() : "N/A");

        auditService.log(AuditAction.STOCK_ADD, DomainEntityType.Stock.name(), stock.getId(),
                username, detailsMessage, metadata);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public StockTransfer startTransfer(Long transferId) {
        logger.info("Starting transfer with id: {}", transferId);
        StockTransfer transfer = lockTransferOrThrow(transferId);

        if (transfer.getStatus() != TransferStatus.PENDING) {
            logger.warn("Transfer cannot be started. Current status: {}", transfer.getStatus());
            throw new WarehouseManagementException(ErrorCode.ONLY_PENDING_CAN_BE_STARTED);
        }

        boolean isAdminUser = isCurrentUserAdmin();
        
        // If transfer was created by non-admin and needs approval, check if it's already approved
        if (transfer.getApprovalStatus() == TransferApprovalStatus.PENDING) {
            if (!isAdminUser) {
                // Non-admin trying to start a pending approval transfer - should not happen, but handle gracefully
                StockTransfer saved = submitStartApprovalRequest(transfer);
                logger.info("Transfer {} awaiting approval before start", saved.getId());
                return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
            }
            // Admin is approving and starting the transfer
            transfer.setApprovalStatus(TransferApprovalStatus.APPROVED);
            transfer.setApprovalDecisionBy(CurrentUser.usernameOrSystem());
            transfer.setApprovalDecisionAt(LocalDateTime.now());
        } else if (!isAdminUser && transfer.getApprovalStatus() == TransferApprovalStatus.NONE) {
            // Non-admin trying to start a transfer that was created without approval (shouldn't happen for new flow)
            StockTransfer saved = submitStartApprovalRequest(transfer);
            logger.info("Transfer {} awaiting approval before start", saved.getId());
            return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
        }

        reserveAndPutOnTheRoad(transfer, ShortageApproval.none());
        linkedOrders.afterShipment(transfer, ShipmentStage.ON_THE_ROAD);
        StockTransfer saved = stockTransferRepository.save(transfer);
        String username = CurrentUser.usernameOrSystem();
        AuditMetadata metadata = buildTransferMetadata(saved);
        auditService.log(AuditAction.TRANSFER_START, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                String.format("Transfer yola çıkarıldı: %s | Ürünler=%s (Stok rezerve edildi)",
                        describeRoute(saved), describeItems(saved)),
                metadata);
        if (isAdminUser) {
            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_STARTED_TITLE,
                    String.format("Kullanıcı %s, #%d numaralı transferi yola çıkardı. Ürünler: %s", username, saved.getId(), describeItems(saved)),
                    saved));
        }
        notifyAdminIfNonAdmin(saved, "yola çıkardı");
        logger.info("Transfer started successfully with id: {}", saved.getId());
        
        // Fetch with relations again to avoid LazyInitializationException in mapper
        return stockTransferRepository.findByIdWithRelations(saved.getId())
                .orElse(saved);
    }

    @Override
    public StockTransfer completeScheduledDelivery(Long transferId, String completionNote,
                                                   List<AcknowledgedShortage> acknowledged) {
        return completeTransfer(transferId, completionNote, ShortageApproval.of(acknowledged));
    }

    @Override
    public StockTransfer completeTransfer(Long transferId, String completionNote) {
        return completeTransfer(transferId, completionNote, ShortageApproval.none());
    }

    private StockTransfer completeTransfer(Long transferId, String completionNote, ShortageApproval approval) {
        logger.info("Completing transfer with id: {}", transferId);
        StockTransfer transfer = lockTransferOrThrow(transferId);

        if (transfer.getStatus() == TransferStatus.COMPLETED) {
            logger.info("Transfer already completed, returning existing record. Transfer id: {}", transferId);
            return stockTransferRepository.findByIdWithRelations(transferId).orElse(transfer);
        }
        if (transfer.getStatus() == TransferStatus.CANCELLED) {
            logger.warn("Cannot complete cancelled transfer. Transfer id: {}", transferId);
            throw new WarehouseManagementException(ErrorCode.CANNOT_CANCEL_COMPLETED);
        }
        requireMayMoveLinkedOrder(transfer);

        List<StockTransferItem> items = getTransferItemsOrFallback(transfer);
        Order order = lockOrderAndStock(transfer.getOrderId(), items, transfer.getSourceWarehouse());
        boolean onTheRoad = transfer.getStatus() == TransferStatus.IN_TRANSIT;
        List<ClosingLine> lines = closeOrderShares(order, transfer, items, onTheRoad);
        // Yola çıkmış sıradan sevkiyata sorulmaz: rezervesi alınmıştı ve mal gitti. Planlı teslimatın
        // malı ise hâlâ depodadır; gelmemişse kapatan kişi bunu bilerek onaylamalı.
        if (!onTheRoad || transfer.getScheduledDeliveryAt() != null) {
            approval.require(demandsOfClosing(order, lines));
        }
        takeOut(lines, transfer);

        if (isWarehouseTransfer(transfer)) {
            addStockToDestination(transfer, items);
        }

        transfer.setStatus(TransferStatus.COMPLETED);
        transfer.setCompletedDate(LocalDateTime.now());
        linkedOrders.afterShipment(transfer, completionStageOf(transfer));
        if (completionNote != null && !completionNote.trim().isEmpty()) {
            transfer.setCompletionNote(completionNote.trim());
        } else if (transfer.getTransferType() == TransferType.CUSTOMER_DELIVERY) {
            transfer.setCompletionNote(null);
        }
        StockTransfer saved = stockTransferRepository.save(transfer);
        String username = CurrentUser.usernameOrSystem();
        boolean isAdminUser = isCurrentUserAdmin();
        AuditMetadata metadata = buildTransferMetadata(saved);
        auditService.log(AuditAction.TRANSFER_COMPLETE, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                String.format("Transfer tamamlandı: %s | Ürünler=%s",
                        describeRoute(saved), describeItems(saved)),
                metadata);
        if (isAdminUser) {
            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_COMPLETED_TITLE,
                    String.format("Kullanıcı %s, #%d numaralı transferi tamamladı. Ürünler: %s", username, saved.getId(), describeItems(saved)),
                    saved));
        }
        notifyAdminIfNonAdmin(saved, "tamamladı");
        // Şimdi kesilen makbuzun numarası henüz yok; onu makbuzu kesen servis bildirir.
        if (onTheRoad) notifyShortage(saved);
        logger.info("Transfer completed successfully with id: {}", saved.getId());
        
        // Fetch with relations again to avoid LazyInitializationException in mapper
        return stockTransferRepository.findByIdWithRelations(saved.getId())
                .orElse(saved);
    }

    /**
     * Kapanan kalem.
     *
     * @param row malın çıktığı satır; silindiyse {@code null}
     * @param closed siparişin payından kapattığı adet
     * @param deductedByOrder siparişin kendi tesliminde stoktan zaten düşmüş adet
     * @param own bırakacağı kendi rezervesi
     */
    private record ClosingLine(StockTransferItem item, Stock row, int closed, int deductedByOrder, int own) {

        /** Kaleme yazılınca {@link StockTransferItem#deductedHere()} olacak adet. */
        int leaving() {
            return Math.max(0, item.getQuantity() - deductedByOrder - item.getUntouchedQuantity());
        }
    }

    /**
     * Kalemlerin siparişten kapattığı payları kapatır; stoğa dokunmaz.
     *
     * <p>Bütün satırların sahipliği önceden kalkar ve sonuçlar kalemlere burada yazılmaz: sevkiyat
     * hâlâ yolda sayıldığı için araya yazılan adet, öbür satıra kapanmamış bir sahiplik gibi görünür
     * ve ona başka depodaki payı kapattırırdı.</p>
     */
    private List<ClosingLine> closeOrderShares(Order order, StockTransfer transfer, List<StockTransferItem> items,
                                               boolean onTheRoad) {
        Map<String, Stock> sourceStocks = onTheRoad
                ? loadRemainingSourceStocks(transfer, items)
                : loadSourceStocks(transfer.getSourceWarehouse(), items);
        Map<Long, Integer> alreadyDeducted = deliveredWithoutShipment(order, transfer, items);
        Map<Long, Integer> unclaimed = unclaimedUnits(order, items);
        List<HeldUnits> heldByLine = items.stream()
                .map(item -> holdOf(item, onTheRoad ? sourceStocks.get(stockKey(item)) : null)).toList();
        // Sipariş teslim edilirken bu sevkiyatın payından düşen adet, sonradan geri gelip yeniden
        // ayrılan maldan önce sayılır; yoksa o mal ikinci kez düşerdi.
        List<Integer> deliveredByLine = matchDelivery(transfer, items, alreadyDeducted);
        items.forEach(item -> {
            item.setOrderQuantity(0);
            item.setDeductedByOrder(0);
        });
        List<ClosingLine> lines = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            StockTransferItem item = items.get(i);
            Stock sourceStock = sourceStocks.get(stockKey(item));
            Long productId = item.getProduct().getId();
            int closed = 0;
            int deductedByOrder = deliveredByLine.get(i);
            if (order != null) {
                // Yola çıkarken sahiplenilmemiş ama hâlâ açık duran pay da bu malla kapanır.
                int claimed = heldByLine.get(i).claimed();
                int extra = takeUpTo(item.getQuantity() - deductedByOrder - claimed, unclaimed, productId);
                closed = orderAllocations.consume(order, productId, sourceStock, claimed + extra);
                // Payı kalmayan kısım: sipariş arada kendi yolundan teslim edildiyse stoktan
                // düşmüştür. İptal edildiyse sıradan mal gibi buradan düşer. Siparişin bu sevkiyata
                // bıraktığı mal ise düşmemiştir; siparişin düşürdüğü, başka yolla çıkan maldır.
                int maybeDeducted = item.getQuantity() - deductedByOrder - closed - item.getReleasedByOrder();
                deductedByOrder += takeUpTo(Math.max(0, maybeDeducted), alreadyDeducted, productId);
            }
            lines.add(new ClosingLine(item, sourceStock, closed, deductedByOrder, heldByLine.get(i).own()));
        }
        return lines;
    }

    /**
     * Kalem başına, açık paydan önce siparişin kendi teslimiyle eşleşen adet.
     *
     * <p>Elle fiş geçmişteki çıkışı anlattığı için bütün adedi önce o teslimle eşleşir: önce stoktan
     * düşecek kalemler, artanla "yalnızca makbuza yaz" seçilenler. İkinciler atlansaydı geri gelip
     * müşteriye yeniden ayrılmış malın payını kapatır, o mal satışa açılırdı.</p>
     */
    private static List<Integer> matchDelivery(StockTransfer transfer, List<StockTransferItem> items,
                                               Map<Long, Integer> alreadyDeducted) {
        // Fiş no'su yoldayken yazılmış sevkiyatta, iade edilen siparişin bıraktığı mal eşleşmez.
        boolean fromPaperSlip = transfer.getPaperSlipNo() != null;
        List<Integer> units = new ArrayList<>();
        for (StockTransferItem item : items) {
            units.add(takeUpTo(fromPaperSlip ? item.deductedHere() - item.getReleasedByOrder()
                    : item.getDeductedByOrder(), alreadyDeducted, item.getProduct().getId()));
        }
        if (!fromPaperSlip) return units;
        for (int i = 0; i < items.size(); i++) {
            StockTransferItem item = items.get(i);
            units.set(i, units.get(i)
                    + takeUpTo(item.getQuantity() - units.get(i) - item.getReleasedByOrder(),
                            alreadyDeducted, item.getProduct().getId()));
        }
        return units;
    }

    /** Paylar kapandıktan sonraki istek: kapanan adet serbesttir, siparişin kalanı ayrıca sayılır. */
    private List<Demand> demandsOfClosing(Order order, List<ClosingLine> lines) {
        Set<Long> counted = new HashSet<>();
        return lines.stream().filter(line -> line.row() != null).map(line -> new Demand(line.row(), line.leaving(),
                // Ürün kalemden okunur: satırın ürünü sonradan düzeltilmiş olabilir, pay eski ürünündür.
                line.own() + orderClaimOnce(order, line.item().getProduct().getId(), line.row(), counted))).toList();
    }

    /** Malı stoktan düşer, kendi rezervelerini kapatır ve sonucu kalemlere yazar. */
    private void takeOut(List<ClosingLine> lines, StockTransfer transfer) {
        Map<Long, Stock> rows = new HashMap<>();
        for (ClosingLine line : lines) {
            StockTransferItem item = line.item();
            int leaving = line.leaving();
            item.setOrderQuantity(line.closed() + line.deductedByOrder());
            item.setDeductedByOrder(line.deductedByOrder());
            // Siparişin tesliminde düşmüş adet ayrıca "stoğa dokunmadı" sayılmaz.
            item.setUntouchedQuantity(item.getQuantity() - line.deductedByOrder() - leaving);
            Stock row = line.row();
            if (row == null) continue;
            deductStock(row, leaving, line.own(), line.own() + line.closed() > 0, transfer);
            if (item.getStockId() == null) item.setStockId(row.getId());
            rows.put(row.getId(), row);
        }
        writeShortages(lines.stream().map(ClosingLine::item).toList(), rows);
    }

    /**
     * Taşıyıcısı sonradan girilecek çıkışta mal henüz servisin elindedir. İleri tarihli çıkış ise
     * mal müşteriye ulaşınca kapatılır.
     */
    private static ShipmentStage completionStageOf(StockTransfer transfer) {
        return transfer.isCarrierPending() && transfer.getScheduledDeliveryAt() == null
                ? ShipmentStage.HANDED_TO_SERVICE : ShipmentStage.DELIVERED_TO_CUSTOMER;
    }

    @Override
    public StockTransfer cancelTransfer(Long transferId, String cancellationReason) {
        logger.info("Cancelling transfer with id: {}", transferId);
        StockTransfer transfer = lockTransferOrThrow(transferId);

        if (transfer.getStatus() == TransferStatus.COMPLETED) {
            logger.warn("Cannot cancel completed transfer. Transfer id: {}", transferId);
            throw new WarehouseManagementException(ErrorCode.CANNOT_CANCEL_COMPLETED);
        }
        if (transfer.getStatus() == TransferStatus.CANCELLED) {
            logger.warn("Transfer already cancelled. Transfer id: {}", transferId);
            throw new WarehouseManagementException(ErrorCode.TRANSFER_ALREADY_CANCELLED);
        }

        boolean wasOnTheRoad = transfer.getStatus() == TransferStatus.IN_TRANSIT;
        if (wasOnTheRoad) {
            requireMayMoveLinkedOrder(transfer);
            List<StockTransferItem> items = getTransferItemsOrFallback(transfer);
            Order order = lockOrderAndStock(transfer.getOrderId(), items, transfer.getSourceWarehouse());
            Map<Long, Integer> freedFromDelivery = unitsDeductedByOrder(items);
            releaseOwnReservations(transfer, items);
            handReleasedUnits(order, transfer, Map.of(), freedFromDelivery);
        }

        transfer.setStatus(TransferStatus.CANCELLED);
        transfer.setCancelledDate(LocalDateTime.now());
        transfer.setCancellationReason(cancellationReason);
        StockTransfer saved = stockTransferRepository.save(transfer);
        if (wasOnTheRoad) linkedOrders.afterCorrection(saved, SHIPMENT_REMOVED_NOTE);
        String username = CurrentUser.usernameOrSystem();
        boolean isAdminUser = isCurrentUserAdmin();
        AuditMetadata metadata = buildTransferMetadata(saved);
        auditService.log(AuditAction.TRANSFER_CANCEL, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                String.format("Transfer iptal edildi: Sebep=%s", cancellationReason),
                metadata);
        if (isAdminUser) {
            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_CANCELLED_TITLE,
                    String.format("Kullanıcı %s, #%d numaralı transferi iptal etti. Sebep: %s", username, saved.getId(), cancellationReason),
                    saved));
        }
        logger.info("Transfer cancelled successfully with id: {}", saved.getId());
        
        // Fetch with relations again to avoid LazyInitializationException in mapper
        return stockTransferRepository.findByIdWithRelations(saved.getId())
                .orElse(saved);
    }

    @Override
    public StockTransfer updateTransfer(Long transferId, StockTransfer updatedTransfer) {
        logger.info("Updating transfer with id: {}", transferId);
        StockTransfer transfer = lockTransferOrThrow(transferId);

        if (transfer.getStatus() != TransferStatus.PENDING) {
            logger.warn("Only pending transfers can be updated. Current status: {}", transfer.getStatus());
            throw new WarehouseManagementException(ErrorCode.ONLY_PENDING_CAN_BE_UPDATED);
        }

        updateTransferFields(transfer, updatedTransfer);

        StockTransfer saved = stockTransferRepository.save(transfer);
        String username = CurrentUser.usernameOrSystem();
        AuditMetadata metadata = buildTransferMetadata(saved);
        auditService.log(AuditAction.TRANSFER_UPDATE, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                "Transfer güncellendi", metadata);
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_UPDATED_TITLE,
                String.format("Kullanıcı %s, #%d numaralı transferi güncelledi.", username, saved.getId()),
                saved));
        logger.info("Transfer updated successfully with id: {}", saved.getId());
        
        // Fetch with relations again to avoid LazyInitializationException in mapper
        return stockTransferRepository.findByIdWithRelations(saved.getId())
                .orElse(saved);
    }

    @Override
    public StockTransferDeletionResult deleteTransfer(Long transferId, String adminSecurityCode) {
        logger.info("Deleting transfer with id: {}", transferId);
        StockTransfer transfer = lockTransferOrThrow(transferId);
        boolean isAdmin = isCurrentUserAdmin();

        if (!isAdmin) {
            StockTransferDeletionResult result = submitDeletionApprovalRequest(transfer);
            logger.info("Deletion approval requested for transfer id {}", transferId);
            return result;
        }

        adminSecurityService.requireSecurityCodeForAdmin(adminSecurityCode);

        // Her durumda silinebilir; ama önce stoğa bıraktığı iz geri alınıyor. Mükerrer
        // girilen bir çıkışın biri silindiğinde stok, hiç girilmemiş gibi olmalı.
        AuditMetadata metadata = buildTransferMetadata(transfer);
        reverseStockEffects(transfer, "silindi");
        deliveryReceiptService.deleteForTransfer(transfer.getId());
        stockTransferRepository.delete(transfer);
        linkedOrders.afterCorrection(transfer, SHIPMENT_REMOVED_NOTE);
        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_DELETE, DomainEntityType.StockTransfer.name(), transferId, username,
                String.format("Transfer silindi: %s | Ürünler=%s", describeRoute(transfer), describeItems(transfer)), metadata);
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_DELETED_TITLE,
                String.format("Kullanıcı %s, #%d numaralı transferi sildi. Rota: %s | Ürünler: %s", username, transferId, describeRoute(transfer), describeItems(transfer)),
                transfer));
        logger.info("Transfer deleted successfully with id: {}", transferId);
        return StockTransferDeletionResult.deleted();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockTransfer> getTransferRequestsForCurrentUser() {
        String username = CurrentUser.usernameOrSystem();
        logger.debug("Fetching transfer requests for user: {}", username);
        List<StockTransfer> allUserTransfers = stockTransferRepository.findAllByCreatedByOrderByTransferDateDesc(username);
        // Filter transfers that have approval status (PENDING, APPROVED, REJECTED)
        return allUserTransfers.stream()
                .filter(t -> t.getApprovalStatus() != null && t.getApprovalStatus() != TransferApprovalStatus.NONE)
                .collect(Collectors.toList());
    }

    @Override
    public BulkDeleteResponse deleteTransfers(List<Long> transferIds) {
        if (transferIds == null || transferIds.isEmpty()) {
            logger.warn("Attempted to delete transfers with empty list");
            return new BulkDeleteResponse(0, 0, List.of());
        }
        
        logger.info("Deleting {} transfers", transferIds.size());
        String username = CurrentUser.usernameOrSystem();
        List<BulkDeleteResponse.DeleteError> errors = new java.util.ArrayList<>();
        int successCount = 0;
        
        for (Long transferId : transferIds) {
            try {
                StockTransfer transfer = lockTransferOrThrow(transferId);

                AuditMetadata metadata = buildTransferMetadata(transfer);
                reverseStockEffects(transfer, "silindi");
                deliveryReceiptService.deleteForTransfer(transfer.getId());
                stockTransferRepository.delete(transfer);
                linkedOrders.afterCorrection(transfer, SHIPMENT_REMOVED_NOTE);
                auditService.log(AuditAction.TRANSFER_DELETE, DomainEntityType.StockTransfer.name(), transferId, username,
                        String.format("Transfer silindi: %s | Ürünler=%s", describeRoute(transfer), describeItems(transfer)), metadata);
                successCount++;
                logger.debug("Transfer deleted successfully with id: {}", transferId);
            } catch (WarehouseManagementException e) {
                // Catch domain exceptions
                StockTransfer transfer = null;
                try {
                    transfer = getTransferByIdOrThrow(transferId);
                } catch (Exception ex) {
                    // Transfer not found
                }
                String transferInfo = transfer != null 
                    ? String.format("Transfer #%d (%s → %s)", transferId,
                        transfer.getSourceWarehouse() != null ? transfer.getSourceWarehouse().getName() : "Bilinmeyen",
                        transfer.getDestinationWarehouse() != null ? transfer.getDestinationWarehouse().getName() 
                            : (transfer.getCustomerFullName() != null ? transfer.getCustomerFullName() : "Bilinmeyen"))
                    : String.format("Transfer #%d", transferId);

                errors.add(new BulkDeleteResponse.DeleteError(
                    transferId,
                    transferInfo,
                    null, // No SKU for a transfer
                    e.getErrorCode().getCode(),
                    e.getMessage()
                ));
                logger.warn("Cannot delete transfer with id {}: {}", transferId, e.getMessage());
            } catch (Exception e) {
                // Other errors
                StockTransfer transfer = null;
                try {
                    transfer = getTransferByIdOrThrow(transferId);
                } catch (Exception ex) {
                    // Transfer not found
                }
                String transferInfo = transfer != null 
                    ? String.format("Transfer #%d (%s → %s)", transferId,
                        transfer.getSourceWarehouse() != null ? transfer.getSourceWarehouse().getName() : "Bilinmeyen",
                        transfer.getDestinationWarehouse() != null ? transfer.getDestinationWarehouse().getName() 
                            : (transfer.getCustomerFullName() != null ? transfer.getCustomerFullName() : "Bilinmeyen"))
                    : String.format("Transfer #%d", transferId);
                
                errors.add(new BulkDeleteResponse.DeleteError(
                    transferId,
                    transferInfo,
                    null,
                    ErrorCode.INTERNAL_SERVER_ERROR.getCode(),
                    "Transfer silinirken beklenmeyen bir hata oluştu: " + e.getMessage()
                ));
                logger.error("Error deleting transfer {}: {}", transferId, e.getMessage(), e);
            }
        }
        
        if (successCount > 0) {
            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_DELETED_TITLE,
                    String.format("Kullanıcı %s, %d adet transferi sildi.", username, successCount),
                    null));
        }
        
        logger.info("Batch delete completed: {} successful, {} errors", successCount, errors.size());
        return new BulkDeleteResponse(successCount, errors.size(), errors);
    }

    @Override
    public List<StockTransfer> getTransferApprovals(TransferApprovalStatus status) {
        TransferApprovalStatus effectiveStatus = status != null ? status : TransferApprovalStatus.PENDING;
        if (effectiveStatus == TransferApprovalStatus.NONE) {
            return List.of();
        }
        return stockTransferRepository.findByApprovalStatusOrderByTransferDateDesc(effectiveStatus);
    }

    @Override
    public long countTransferApprovals(TransferApprovalStatus status) {
        TransferApprovalStatus effectiveStatus = status != null ? status : TransferApprovalStatus.PENDING;
        if (effectiveStatus == TransferApprovalStatus.NONE) {
            return 0;
        }
        return stockTransferRepository.countByApprovalStatus(effectiveStatus);
    }

    @Override
    public StockTransfer approveTransferStart(Long transferId, String approvalNote, String adminSecurityCode) {
        StockTransfer transfer = lockTransferOrThrow(transferId);
        if (transfer.getApprovalStatus() != TransferApprovalStatus.PENDING) {
            throw new WarehouseManagementException(ErrorCode.INVALID_TRANSFER_STATUS, "Onay bekleyen transfer bulunamadı");
        }
        String username = CurrentUser.usernameOrSystem();
        String trimmedNote = approvalNote != null && !approvalNote.trim().isEmpty() ? approvalNote.trim() : null;

        if (transfer.isDeleteRequest()) {
            adminSecurityService.requireSecurityCodeForAdmin(adminSecurityCode);
            // Kayıt iptal edilmiş olarak kalıyor; iptal edilmiş bir sevkiyatın stokta izi
            // olmamalı, yoksa onaylanan silme talebi düşülen malı rafa hiç geri koymaz.
            reverseStockEffects(transfer, "silme talebi onaylandı");
            transfer.setApprovalStatus(TransferApprovalStatus.APPROVED);
            transfer.setApprovalDecisionBy(username);
            transfer.setApprovalDecisionAt(LocalDateTime.now());
            transfer.setApprovalNote(trimmedNote);
            transfer.setStatus(TransferStatus.CANCELLED);
            transfer.setCancellationReason(trimmedNote != null ? trimmedNote : "Silme talebi onaylandı");
            StockTransfer saved = stockTransferRepository.save(transfer);
            linkedOrders.afterCorrection(saved, SHIPMENT_REMOVED_NOTE);

            AuditMetadata metadata = buildTransferMetadata(saved);
            auditService.log(AuditAction.TRANSFER_DELETE, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                    String.format("Transfer silme talebi onaylandı: %s | Ürünler=%s",
                            describeRoute(saved), describeItems(saved)), metadata);

            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_DELETED_TITLE,
                    String.format("Yönetici %s, #%d numaralı transferin silme talebini onayladı. Rota: %s",
                            username, saved.getId(), describeRoute(saved)),
                    saved));
            return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
        }

        // Don't require a security code for normal approvals
        transfer.setApprovalStatus(TransferApprovalStatus.APPROVED);
        transfer.setApprovalDecisionBy(username);
        transfer.setApprovalDecisionAt(LocalDateTime.now());
        transfer.setApprovalNote(trimmedNote);
        stockTransferRepository.save(transfer);

        // Start the transfer (admin approval bypasses the approval check in startTransfer)
        StockTransfer started = startTransfer(transferId);
        
        // Notify admins
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_APPROVAL_APPROVED_TITLE,
                String.format("Yönetici %s, #%d numaralı transferi onayladı ve başlattı. Rota: %s",
                        username, started.getId(), describeRoute(started)),
                started));
        
        // Notify the user who created the transfer (notification will be visible to all admins and the user can see it in their requests)
        AuditMetadata metadata = buildTransferMetadata(started);
        auditService.log(AuditAction.TRANSFER_APPROVE, DomainEntityType.StockTransfer.name(), started.getId(), username,
                String.format("Transfer onaylandı ve başlatıldı: %s | Ürünler=%s",
                        describeRoute(started), describeItems(started)),
                metadata);
        
        return started;
    }

    @Override
    public StockTransfer rejectTransferStart(Long transferId, String rejectionReason) {
        StockTransfer transfer = lockTransferOrThrow(transferId);
        if (transfer.getApprovalStatus() != TransferApprovalStatus.PENDING) {
            throw new WarehouseManagementException(ErrorCode.INVALID_TRANSFER_STATUS, "Onay bekleyen transfer bulunamadı");
        }
        String username = CurrentUser.usernameOrSystem();
        String trimmedReason = rejectionReason != null && !rejectionReason.trim().isEmpty() ? rejectionReason.trim() : null;
        if ("DELETE_REQUEST".equalsIgnoreCase(transfer.getApprovalNote())) {
            transfer.setApprovalStatus(TransferApprovalStatus.REJECTED);
            transfer.setApprovalDecisionBy(username);
            transfer.setApprovalDecisionAt(LocalDateTime.now());
            transfer.setApprovalNote(trimmedReason);
            StockTransfer saved = stockTransferRepository.save(transfer);

            notificationService.create(buildTransferNotification(
                    NotificationMessages.TRANSFER_APPROVAL_REJECTED_TITLE,
                    String.format("Yönetici %s, #%d numaralı transferin silme talebini reddetti.%s",
                            username,
                            saved.getId(),
                            trimmedReason != null ? " Not: " + trimmedReason : ""),
                    saved));

            AuditMetadata metadata = buildTransferMetadata(saved);
            auditService.log(AuditAction.TRANSFER_REJECT, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                    String.format("Transfer silme talebi reddedildi: %s%s",
                            describeRoute(saved),
                            trimmedReason != null ? " | Not: " + trimmedReason : ""),
                    metadata);
            return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
        }
        transfer.setApprovalStatus(TransferApprovalStatus.REJECTED);
        transfer.setApprovalDecisionBy(username);
        transfer.setApprovalDecisionAt(LocalDateTime.now());
        transfer.setApprovalNote(trimmedReason);
        StockTransfer saved = stockTransferRepository.save(transfer);
        
        // Notify admins
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_APPROVAL_REJECTED_TITLE,
                String.format("Yönetici %s, #%d numaralı transferi reddetti.%s",
                        username,
                        saved.getId(),
                        trimmedReason != null ? " Not: " + trimmedReason : ""),
                saved));
        
        // Log rejection for audit trail
        AuditMetadata metadata = buildTransferMetadata(saved);
        auditService.log(AuditAction.TRANSFER_REJECT, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                String.format("Transfer reddedildi: %s | Ürünler=%s%s",
                        describeRoute(saved), describeItems(saved),
                        trimmedReason != null ? " | Not: " + trimmedReason : ""),
                metadata);
        
        return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
    }

    private StockTransferDeletionResult submitDeletionApprovalRequest(StockTransfer transfer) {
        // Avoid duplicating pending delete requests
        if (transfer.isDeleteRequest()
                && transfer.getApprovalStatus() == TransferApprovalStatus.PENDING) {
            return StockTransferDeletionResult.approval("Silme talebi zaten iletilmiş durumda.");
        }

        String username = CurrentUser.usernameOrSystem();
        transfer.setApprovalStatus(TransferApprovalStatus.PENDING);
        transfer.setApprovalRequestedBy(username);
        transfer.setApprovalRequestedAt(LocalDateTime.now());
        transfer.setApprovalDecisionBy(null);
        transfer.setApprovalDecisionAt(null);
        transfer.setApprovalNote(null);
        transfer.setDeleteRequest(true);
        StockTransfer saved = stockTransferRepository.save(transfer);

        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_DELETE_REQUEST_TITLE,
                String.format("Kullanıcı %s, #%d numaralı transferin silinmesi için onay istedi. Rota: %s", username, saved.getId(), describeRoute(saved)),
                saved));

        return StockTransferDeletionResult.approval("Silme talebi yöneticilere iletildi. Onaylandığında kayıt silinecek.");
    }

    /**
     * Sevkiyatın stoğa bıraktığı net izi geri alır; sevkiyat hiç girilmemiş gibi olur.
     *
     * <p>Net iz duruma göre belli, hangi yoldan oraya gelindiğine göre değil:</p>
     * <ul>
     *   <li>PENDING / CANCELLED: iz yok.</li>
     *   <li>IN_TRANSIT (yolda ya da planlı çıkış): sevkiyatın kendi rezervasyonu —
     *       kalem adedinden bağlı siparişin zaten tuttuğu pay çıkarılmış hâli.
     *       {@link #cancelTransfer} ile aynı geri bırakma.</li>
     *   <li>COMPLETED: kaynakta, bu sevkiyatın düşürdüğü adet ({@code deductedHere}) kadar düşüş ve
     *       siparişin rezervasyon payı kadar rezerv tüketimi (yoldan da beklemeden de tamamlansa net etki bu); depo
     *       transferinde ayrıca hedefe eklenen adet. Siparişin payı yeniden açılır ve varsa
     *       öbür canlı sevkiyatına geçer; siparişin kendi tesliminde düşmüş adet de öyle.</li>
     * </ul>
     *
     * <p>Mükerrer iki kaydın hangisi silinirse silinsin sonuç aynı: ikisi de aynı adımları
     * attığı için birinin aynasını almak, tek kayıt girilmiş hâle döndürür.</p>
     *
     * <p>Bütün kontroller stok hareket etmeden önce yapılıyor; reddedilen silme depoya
     * dokunmamış olmalı.</p>
     */
    private void reverseStockEffects(StockTransfer transfer, String actionLabel) {
        TransferStatus status = transfer.getStatus();
        if (status != TransferStatus.IN_TRANSIT && status != TransferStatus.COMPLETED) {
            return;
        }
        if (transfer.getReturnedQuantity() != null && transfer.getReturnedQuantity() > 0) {
            // İade, malı rafa koymanın yanında siparişin rezervasyonunu da geri kurmuş
            // olabiliyor; sevkiyatın aynası artık tek başına hesaplanamaz.
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu sevkiyat için iade kaydı var; stok geri alınarak silinemez. "
                            + "Kalan ürünleri iade kaydıyla geri alın.");
        }
        List<StockTransferItem> items = getTransferItemsOrFallback(transfer);
        if (items.isEmpty()) {
            return;
        }
        Order order = lockOrderAndStock(transfer.getOrderId(), items, transfer.getSourceWarehouse());

        Map<Long, Integer> freedFromDelivery = unitsDeductedByOrder(items);
        if (status == TransferStatus.IN_TRANSIT) {
            releaseOwnReservations(transfer, items);
            handReleasedUnits(order, transfer, Map.of(), freedFromDelivery);
            return;
        }

        // Malı siparişin kendi tesliminde düşmüş elle fiş siparişi taşımaz, yalnızca belgeler.
        boolean onlyDocumentsTheOrder = transfer.getPaperSlipNo() != null
                && items.stream().allMatch(item -> item.closedShare() == 0);
        if (!onlyDocumentsTheOrder) requireAnotherLiveShipmentForOrder(transfer, order);
        Map<String, Stock> sourceStocks = loadRemainingSourceStocks(transfer, items);
        Map<Long, Stock> destinationRows = new LinkedHashMap<>();
        Map<Long, Integer> destinationTake = new LinkedHashMap<>();
        if (isWarehouseTransfer(transfer) && transfer.getDestinationWarehouse() != null) {
            for (StockTransferItem item : items) {
                Stock destination = stockRepository
                        .findByProductAndWarehouse(item.getProduct(), transfer.getDestinationWarehouse())
                        .orElseThrow(() -> new WarehouseManagementException(ErrorCode.INSUFFICIENT_STOCK,
                                String.format("%s, %s deposunda artık bulunmuyor; transfer geri alınamaz.",
                                        item.getProduct().getName(),
                                        transfer.getDestinationWarehouse().getName())));
                destinationRows.put(destination.getId(), destination);
                destinationTake.merge(destination.getId(), item.getQuantity(), Integer::sum);
            }
            destinationTake.forEach((stockId, quantity) -> {
                Stock destination = destinationRows.get(stockId);
                if (destination.getAvailableQuantity() < quantity) {
                    // Hedefe giren mal satılmış, rezerve edilmiş ya da başka yere taşınmış.
                    // Eksiye düşürmek sayımı bozar; kullanıcı önce o hareketi düzeltmeli.
                    throw new WarehouseManagementException(ErrorCode.INSUFFICIENT_STOCK,
                            String.format("%s deposunda %s için geri alınacak yeterli stok yok "
                                            + "(kullanılabilir: %d, gereken: %d). Transfer silinemez.",
                                    transfer.getDestinationWarehouse().getName(),
                                    destination.getProduct() != null ? destination.getProduct().getName() : "ürün",
                                    Math.max(0, destination.getAvailableQuantity()), quantity));
                }
            });
        }

        Map<Long, Integer> reopenedShares = new HashMap<>();
        for (StockTransferItem item : items) {
            Stock sourceStock = sourceStocks.get(stockKey(item));
            if (sourceStock == null) {
                // Satırı silinmiş malın payı geri kurulamaz, ama teslimde düşmüş adedi boşa çıkar.
                item.setOrderQuantity(item.closedShare());
                item.setDeductedByOrder(0);
                continue;
            }
            // Siparişin kendi tesliminde düşen ve yalnızca makbuza yazılan adet bu sevkiyatın izi
            // değildir; stoğa dönmez.
            int deductedHere = item.deductedHere();
            sourceStock.setQuantity(sourceStock.getQuantity() + deductedHere);
            if (order != null && item.closedShare() > 0) {
                orderAllocations.restore(order, item.getProduct().getId(), sourceStock, item.closedShare());
                reopenedShares.merge(item.getProduct().getId(), item.closedShare(), Integer::sum);
            }
            item.setOrderQuantity(0);
            item.setDeductedByOrder(0);
            item.setShortageQuantity(0);
            Stock saved = stockRepository.save(sourceStock);
            if (deductedHere > 0) logStockReversal(saved, deductedHere, transfer, actionLabel);
        }
        destinationTake.forEach((stockId, quantity) -> {
            Stock destination = destinationRows.get(stockId);
            destination.setQuantity(destination.getQuantity() - quantity);
            Stock saved = stockRepository.save(destination);
            logStockReversal(saved, -quantity, transfer, actionLabel);
        });
        handReleasedUnits(order, transfer, reopenedShares, freedFromDelivery);
    }

    /** Yoldaki sevkiyatın yalnızca kendi ayırdığını bırakır; siparişin payı siparişte kalır. */
    private void releaseOwnReservations(StockTransfer transfer, List<StockTransferItem> items) {
        Map<String, Stock> sourceStocks = findRemainingSourceStocks(transfer, items);
        for (StockTransferItem item : items) {
            Stock sourceStock = sourceStocks.get(stockKey(item));
            int own = ownReservationOn(sourceStock, item);
            if (own > 0) {
                releaseReservedStock(sourceStock, own);
            }
            item.setOrderQuantity(0);
            item.setDeductedByOrder(0);
            item.setReleasedByOrder(0);
        }
    }

    /** Ürün başına, siparişin kendi tesliminde düşmüş olup bu kalemlerde yazılı duran adet. */
    private static Map<Long, Integer> unitsDeductedByOrder(List<StockTransferItem> items) {
        Map<Long, Integer> units = new HashMap<>();
        items.forEach(item -> units.merge(item.getProduct().getId(), item.getDeductedByOrder(), Integer::sum));
        return units;
    }

    /**
     * Bir sevkiyatın bıraktığı adetleri siparişin öbür sevkiyatlarına geçirir. Elle fiş önce siparişin
     * kendi teslimiyle, makbuz önce açık payla eşleşir; sıra, sevkiyatlar yazılırkenkiyle aynıdır.
     *
     * @param reopenedShares    ürün başına, silinen çıkmış sevkiyatın yeniden açtığı pay. İadede ve
     *                          düzeltmede boştur: orada sipariş malı yeniden bekliyor.
     * @param freedFromDelivery ürün başına, siparişin kendi tesliminde düşmüş olup artık bu sevkiyatta
     *                          yazılı olmayan adet
     */
    private void handReleasedUnits(Order order, StockTransfer released, Map<Long, Integer> reopenedShares,
                                   Map<Long, Integer> freedFromDelivery) {
        if (order == null) return;
        handDeliveredUnits(order, released, freedFromDelivery, true);
        handClaimToOtherShipments(order, released, new HashMap<>(reopenedShares));
        handDeliveredUnits(order, released, freedFromDelivery, false);
    }

    /**
     * Siparişin kendi tesliminde düşmüş adedi, yazılı olduğu sevkiyat onu bırakınca aynı malı anlatan
     * öbür çıkmış sevkiyata yazar. Adet dolu olduğu için o sevkiyat malı stoktan bir daha düşürmüştü;
     * fazladan düşen stoğa döner. Dönmeseydi stok, iki kayıttan hangisinin silindiğine göre değişirdi.
     */
    private void handDeliveredUnits(Order order, StockTransfer released, Map<Long, Integer> freed,
                                    boolean toPaperSlips) {
        if (freed.values().stream().noneMatch(units -> units > 0)) return;
        List<StockTransfer> others = stockTransferRepository.findByOrderId(order.getId()).stream()
                .filter(other -> other.getStatus() == TransferStatus.COMPLETED
                        && !Objects.equals(other.getId(), released.getId())
                        && (other.getPaperSlipNo() != null) == toPaperSlips
                        && mayHaveMissedUnitsOf(released, other))
                .toList();
        others.forEach(other -> takeOverDelivered(order, released, other, freed, true));
        others.forEach(other -> takeOverDelivered(order, released, other, freed, false));
    }

    /**
     * Öbür sevkiyat, adedi bu sevkiyat tuttuğu için mi alamamış olabilir? Elle fiş ne zaman girilirse
     * girilsin o teslimi anlatır. Makbuz ise yalnızca bu kayıttan sonra kapandıysa: önce kapananın
     * siparişi aşan malı başka maldır ve stoğa dönemez.
     */
    private static boolean mayHaveMissedUnitsOf(StockTransfer released, StockTransfer other) {
        return other.getPaperSlipNo() != null || (other.getCompletedDate() != null
                && other.getCompletedDate().isAfter(released.getCreatedAt()));
    }

    /**
     * @param fromStock önce stoktan düşmüş adet devralınır ve stoğa döner; {@code false} iken yalnızca
     *                  makbuza yazılmış adet devralınır, stok değişmez
     */
    private void takeOverDelivered(Order order, StockTransfer released, StockTransfer other,
                                   Map<Long, Integer> freed, boolean fromStock) {
        List<StockTransferItem> items = getTransferItemsOrFallback(other);
        Map<String, Stock> rows = loadRemainingSourceStocks(other, items);
        for (StockTransferItem item : items) {
            Long productId = item.getProduct().getId();
            Stock row = rows.get(stockKey(item));
            if (row == null || freed.getOrDefault(productId, 0) <= 0) continue;
            int wanted = Math.min(fromStock ? item.deductedHere() : item.getUntouchedQuantity(),
                    item.mayMatchDelivery());
            int units = takeUpTo(Math.min(wanted,
                    orderAllocations.deliveredWithoutAnyShipment(order.getId(), productId)), freed, productId);
            if (units <= 0) continue;
            int returnedBefore = Math.min(returnedQuantityOf(item), item.getOrderQuantity());
            item.setOrderQuantity(item.getOrderQuantity() + units);
            item.setDeductedByOrder(item.getDeductedByOrder() + units);
            if (fromStock) {
                row.setQuantity(row.getQuantity() + units);
                item.setShortageQuantity(Math.max(0, item.getShortageQuantity() - units));
                logStockReversal(stockRepository.save(row), units, other,
                        "siparişin tesliminde düşmüş malı #" + released.getId() + " sevkiyatından devraldı");
            } else {
                item.setUntouchedQuantity(item.getUntouchedQuantity() - units);
            }
            int returnedOfOrder = Math.min(returnedQuantityOf(item), item.getOrderQuantity()) - returnedBefore;
            if (returnedOfOrder > 0) settleEarlierReturn(order, other, productId, row, returnedOfOrder);
        }
    }

    /** Devralan sevkiyattan daha önce geri gelen adet artık siparişindir; iade seçimi ona da uygulanır. */
    private void settleEarlierReturn(Order order, StockTransfer returned, Long productId, Stock row, int units) {
        boolean orderStillWaits = transferReturnRepository.findByTransferId(returned.getId()).stream()
                .anyMatch(record -> record.getOrderOutcome() == TransferReturnOrderOutcome.KEEP_ORDER);
        if (orderStillWaits) {
            orderAllocations.restore(order, productId, row, units);
        } else {
            orderAllocations.settleReturned(order, productId, row, units);
        }
    }

    /**
     * Boşa çıkan payı siparişin öbür canlı sevkiyatlarına yazar. Payı başkası sahiplendiği için
     * onlar malı serbest stoktan almıştı; devredilmezse aynı mal iki kez ayrılmış kalır ve
     * siparişin payını hiçbir yol kapatmaz.
     *
     * @param reopened ürün başına, çıkmış sevkiyatların da kapatabileceği pay: mükerrer kaydın kalanı
     *                 teslimatı taşır. Siparişin bundan başka açık payı iadeden sonra yeniden ayrılmıştır,
     *                 onu çıkmış bir sevkiyat kapatamaz.
     */
    private void handClaimToOtherShipments(Order order, StockTransfer released, Map<Long, Integer> reopened) {
        for (StockTransfer other : stockTransferRepository.findByOrderId(order.getId())) {
            boolean onTheRoad = other.getStatus() == TransferStatus.IN_TRANSIT;
            boolean completed = !reopened.isEmpty() && other.getStatus() == TransferStatus.COMPLETED;
            if (Objects.equals(other.getId(), released.getId()) || !(onTheRoad || completed)) continue;
            List<StockTransferItem> items = getTransferItemsOrFallback(other);
            Map<String, Stock> sourceStocks = loadRemainingSourceStocks(other, items);
            for (StockTransferItem item : items) {
                Stock sourceStock = sourceStocks.get(stockKey(item));
                if (sourceStock == null) continue;
                Long productId = item.getProduct().getId();
                int taken;
                if (onTheRoad) {
                    int own = ownReservationOn(sourceStock, item);
                    taken = orderAllocations.claimForShipment(order, productId, sourceStock, ownReservation(item));
                    releaseReservedStock(sourceStock, Math.min(taken, own));
                } else {
                    int stillOut = item.getQuantity() - Math.max(item.getOrderQuantity(), returnedQuantityOf(item));
                    int claimable = orderAllocations.claimable(order.getId(), productId, null);
                    taken = orderAllocations.consume(order, productId, sourceStock,
                            takeUpTo(Math.min(stillOut, claimable), reopened, productId));
                }
                item.setOrderQuantity(item.getOrderQuantity() + taken);
            }
        }
    }

    private static int returnedQuantityOf(StockTransferItem item) {
        return item.getReturnedQuantity() == null ? 0 : item.getReturnedQuantity();
    }

    /** Kalemin kapanıştan önce tuttuğu: siparişin açık payından sahiplendiği ve kendi ayırdığı adet. */
    private record HeldUnits(int claimed, int own) {}

    private static HeldUnits holdOf(StockTransferItem item, Stock reservedRow) {
        return new HeldUnits(item.closedShare(), ownReservationOn(reservedRow, item));
    }

    /** Ürün başına, siparişin yoldaki hiçbir sevkiyatça sahiplenilmemiş açık payı. */
    private Map<Long, Integer> unclaimedUnits(Order order, List<StockTransferItem> items) {
        Map<Long, Integer> units = new HashMap<>();
        if (order == null) return units;
        for (StockTransferItem item : items) {
            units.computeIfAbsent(item.getProduct().getId(), productId ->
                    orderAllocations.claimable(order.getId(), productId, null));
        }
        return units;
    }

    /** Ürün başına, siparişin kendi tesliminde zaten stoktan düşmüş adet. */
    private Map<Long, Integer> deliveredWithoutShipment(Order order, StockTransfer transfer,
                                                        List<StockTransferItem> items) {
        Map<Long, Integer> units = new HashMap<>();
        if (order == null) return units;
        for (StockTransferItem item : items) {
            units.computeIfAbsent(item.getProduct().getId(), productId ->
                    orderAllocations.deliveredWithoutShipment(order.getId(), productId, transfer.getId()));
        }
        return units;
    }

    /**
     * Siparişin tek teslimatı tamamlanmışsa geri alınmaz: sipariş "teslim edildi" görünürken
     * mal rafa ve siparişin rezervine dönerdi, sipariş hiçbir yoldan kapanamazdı. Mükerrer
     * kayıtta diğer teslimat siparişi taşımaya devam ediyor.
     */
    private void requireAnotherLiveShipmentForOrder(StockTransfer transfer, Order order) {
        if (order == null) {
            return;
        }
        boolean anotherLive = stockTransferRepository.findByOrderId(transfer.getOrderId()).stream()
                .anyMatch(other -> !Objects.equals(other.getId(), transfer.getId())
                        && other.getStatus() != TransferStatus.CANCELLED);
        if (!anotherLive) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Bu sevkiyat siparişin tek teslimatı; silinemez. Mal geri geldiyse iade kaydı girin.");
        }
    }

    private void logStockReversal(Stock stock, int signedQuantity, StockTransfer transfer, String actionLabel) {
        Warehouse warehouse = stock.getWarehouse();
        Product product = stock.getProduct();
        boolean added = signedQuantity > 0;
        auditService.log(added ? AuditAction.STOCK_ADD : AuditAction.STOCK_REMOVE,
                DomainEntityType.Stock.name(), stock.getId(), CurrentUser.usernameOrSystem(),
                String.format("Transfer #%d %s, stok hareketi geri alındı: %s%d adet → Yeni=%d | %s | Depo=%s, Ürün=%s",
                        transfer.getId(), actionLabel, added ? "+" : "-", Math.abs(signedQuantity),
                        stock.getQuantity(), describeRoute(transfer),
                        warehouse != null ? warehouse.getName() : "N/A",
                        product != null ? product.getName() : "N/A"),
                AuditMetadata.builder()
                        .warehouseId(warehouse != null ? warehouse.getId() : null)
                        .warehouseName(warehouse != null ? warehouse.getName() : null)
                        .productId(product != null ? product.getId() : null)
                        .productName(product != null ? product.getName() : null)
                        .productSku(product != null ? product.getSku() : null)
                        .quantity(signedQuantity)
                        .transferId(transfer.getId())
                        .build());
    }

    private TransferType validateTransferCreation(StockTransfer transfer, List<StockTransferItem> items) {
        ValidationUtil.requireNonNull(transfer.getSourceWarehouse(), "Source warehouse");
        ValidationUtil.requireNonNull(transfer.getSourceWarehouse().getId(), "Source warehouse ID");
        ValidationUtil.requireNonEmpty(items, "Transfer items");

        TransferType transferType = transfer.getTransferType() != null
                ? transfer.getTransferType()
                : TransferType.WAREHOUSE;
        transfer.setTransferType(transferType);

        if (transferType == TransferType.WAREHOUSE) {
            ValidationUtil.requireNonNull(transfer.getDestinationWarehouse(), "Destination warehouse");
            ValidationUtil.requireNonNull(transfer.getDestinationWarehouse().getId(), "Destination warehouse ID");
        } else {
            ValidationUtil.requireNotBlank(transfer.getCustomerFullName(), "Customer full name");
            ValidationUtil.requireNotBlank(transfer.getCustomerPhone(), "Customer phone");
            ValidationUtil.requireNotBlank(transfer.getCustomerAddress(), "Customer address");
        }

        // The carrier columns are nullable so a depot exit can be recorded before the driver
        // is known, but that is the only shipment allowed to leave them empty. Checked here
        // rather than only on the request DTO so the rule holds for every caller — a blank
        // carrier must not be able to reach the database through some other entry point.
        if (transfer.isCarrierPending()) {
            if (transferType != TransferType.CUSTOMER_DELIVERY) {
                throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        "Taşıyıcısı belirlenmemiş çıkış yalnızca müşteri sevkiyatı olabilir.");
            }
            // The two parties are deliberately not required: the depot exit receipt is meant
            // to be printable with its signature blocks blank and completed by hand at the
            // counter. What identifies this as a depot exit is carrierPending, not a name.
        } else {
            ValidationUtil.requireNotBlank(transfer.getDriverName(), "Driver name");
            ValidationUtil.requireNotBlank(transfer.getDriverTcId(), "Driver TC ID");
            ValidationUtil.requireNotBlank(transfer.getDriverPhone(), "Driver phone");
            ValidationUtil.requireNotBlank(transfer.getVehiclePlate(), "Vehicle plate");
        }
        return transferType;
    }

    /**
     * A customer delivery may be tied to an order (the customer chose "we deliver it
     * ourselves" instead of a cargo provider). Denormalises the order number so listings
     * can show it without joining.
     */
    private void resolveLinkedOrder(StockTransfer transfer, TransferType transferType) {
        if (transfer.getOrderId() == null) {
            transfer.setOrderNumber(null);
            return;
        }
        if (transferType != TransferType.CUSTOMER_DELIVERY) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Sipariş bağlantısı yalnızca müşteri sevkiyatı transferlerinde kullanılabilir");
        }
        com.warehouse.entity.Order order = orderRepository.findById(transfer.getOrderId())
                .orElseThrow(() -> new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                        "Sevkiyata bağlanacak sipariş bulunamadı: " + transfer.getOrderId()));
        transfer.setOrderNumber(order.getOrderNumber());
        // The order always carries a customer record, so the delivery inherits the match for free.
        if (transfer.getCustomerId() == null && order.getCustomer() != null) {
            transfer.setCustomerId(order.getCustomer().getId());
        }
    }

    /** Rejects a customer id that does not exist so the FK never fails deep inside a flush. */
    private void validateCustomerLink(Long customerId) {
        if (customerId == null) return;
        if (!customerRepository.existsById(customerId)) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Eşleştirilecek müşteri bulunamadı: " + customerId);
        }
    }

    @Override
    public StockTransfer linkCustomer(Long transferId, Long customerId) {
        StockTransfer transfer = lockTransferOrThrow(transferId);
        if (transfer.getTransferType() != TransferType.CUSTOMER_DELIVERY) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                    "Yalnızca müşteri sevkiyatları bir müşteri kaydıyla eşleştirilebilir");
        }
        validateCustomerLink(customerId);
        transfer.setCustomerId(customerId);
        StockTransfer saved = stockTransferRepository.save(transfer);
        String username = CurrentUser.usernameOrSystem();
        auditService.log(AuditAction.TRANSFER_UPDATE, DomainEntityType.StockTransfer.name(), saved.getId(), username,
                customerId == null
                        ? "Sevkiyatın müşteri eşleştirmesi kaldırıldı"
                        : "Sevkiyat, e-ticaret müşterisi #" + customerId + " ile eşleştirildi",
                buildTransferMetadata(saved));
        return stockTransferRepository.findByIdWithRelations(saved.getId()).orElse(saved);
    }

    private boolean isWarehouseTransfer(StockTransfer transfer) {
        return transfer.getTransferType() == null || transfer.getTransferType() == TransferType.WAREHOUSE;
    }

    private String describeRoute(StockTransfer transfer) {
        String sourceName = transfer.getSourceWarehouse() != null ? transfer.getSourceWarehouse().getName() : "Bilinmiyor";
        if (isWarehouseTransfer(transfer) && transfer.getDestinationWarehouse() != null) {
            return String.format("%s -> %s", sourceName, transfer.getDestinationWarehouse().getName());
        }
        String customer = transfer.getCustomerFullName();
        if (customer == null || customer.trim().isEmpty()) {
            customer = "Müşteri";
        }
        return String.format("%s -> %s", sourceName, customer);
    }

    private void notifyAdminIfNonAdmin(StockTransfer transfer, String actionVerb) {
        if (isCurrentUserAdmin()) {
            return;
        }
        String username = CurrentUser.usernameOrSystem();
        String verb = actionVerb != null ? actionVerb : "işledi";
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_ADMIN_ALERT_TITLE,
                String.format("Kullanıcı %s, #%d numaralı (%s) %s transferini %s.",
                        username,
                        transfer.getId(),
                        describeRoute(transfer),
                        transfer.getTransferType() == TransferType.CUSTOMER_DELIVERY ? "müşteri sevkiyat" : "depo",
                        verb),
                transfer));
    }

    private boolean isCurrentUserAdmin() {
        return RoleName.ADMIN.name().equalsIgnoreCase(CurrentUser.getRole());
    }

    private boolean isCurrentUserStockOut() {
        return RoleName.STOCK_OUT.name().equalsIgnoreCase(CurrentUser.getRole());
    }

    /**
     * Siparişe bağlı sevkiyatın kapanması ya da yoldan çekilmesi siparişi teslim edip kapıda
     * ödemeyi tahsil edilmiş yapabilir; stok giriş rolü bunu yapamaz. Bağ kayıtta durduğu için
     * URL kuralı ayırt edemez.
     */
    private void requireMayMoveLinkedOrder(StockTransfer transfer) {
        if (transfer.getOrderId() == null || isCurrentUserAdmin() || isCurrentUserStockOut()) return;
        throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                "Siparişe bağlı sevkiyatı yalnızca yönetici veya stok çıkış yetkisi olan "
                        + "kullanıcı tamamlayabilir ya da yoldayken iptal edebilir.");
    }

    /**
     * Depo çıkışında onay kuyruğunda işi olmayan satırı kuyruktan çıkarır.
     *
     * <p>{@code createTransfer}, yönetici olmayan her transferi onay kuyruğuna koyuyor
     * (approvalStatus = PENDING, not = "START_REQUEST"): normal bir sevkiyatta mal henüz
     * depoda durur ve stoğun düşmesi yöneticinin onayına bağlıdır.</p>
     *
     * <p>Depo çıkışında onaylanacak bir şey yok. Kâğıt, mal binadan çıkarken imzalanıyor;
     * bu yüzden çağıran metot hemen ardından {@code completeTransfer} çağırıp stoğu düşüyor.
     * Satır kuyrukta bırakılsaydı yönetici onayladığında {@code approveTransferStart}
     * {@code startTransfer}'i çağırır, tamamlanmış bir transferi başlatmaya çalışıp
     * ONLY_PENDING_CAN_BE_STARTED ile patlardı — üstelik işlem geri sarıldığı için satır
     * kuyruktan hiç düşmez, yönetici o kaydı hiçbir zaman temizleyemezdi.</p>
     *
     * <p>Denetim kaybolmuyor: {@code completeTransfer} içindeki {@code notifyAdminIfNonAdmin}
     * yöneticiye bildirim düşürüyor ve işlem TRANSFER_CREATE / TRANSFER_COMPLETE olarak audit
     * log'a yazılıyor. Değişen tek şey, olmuş bir işin onay bekliyormuş gibi görünmemesi.</p>
     */
    private StockTransfer clearStartApprovalForHandover(StockTransfer created) {
        if (created.getApprovalStatus() != TransferApprovalStatus.PENDING) {
            return created;
        }
        created.setApprovalStatus(TransferApprovalStatus.NONE);
        created.setApprovalRequestedBy(null);
        created.setApprovalRequestedAt(null);
        created.setApprovalNote(null);
        return stockTransferRepository.save(created);
    }

    private void reserveStockForTransfer(Stock stock, Integer quantity, StockTransfer transfer) {
        stock.setReservedQuantity(stock.getReservedQuantity() + quantity);
        Stock saved = stockRepository.save(stock);
        
        // Log stock reservation for transfer
        String username = CurrentUser.usernameOrSystem();
        Warehouse warehouse = saved.getWarehouse();
        Product product = saved.getProduct();
        boolean isEmanetDepo = warehouse != null && warehouse.getWarehouseType() == WarehouseType.EMANET_DEPO;
        String customerName = isEmanetDepo ? saved.getCustomerName() : null;
        String customerPhone = isEmanetDepo ? saved.getCustomerPhone() : null;
        
        String transferInfo = String.format("Transfer #%d", transfer.getId());
        String routeInfo = describeRoute(transfer);
        if (routeInfo != null && !routeInfo.isEmpty()) {
            transferInfo += " - " + routeInfo;
        }
        
        AuditMetadata metadata = AuditMetadata.builder()
                .warehouseId(warehouse != null ? warehouse.getId() : null)
                .warehouseName(warehouse != null ? warehouse.getName() : null)
                .productId(product != null ? product.getId() : null)
                .productName(product != null ? product.getName() : null)
                .productSku(product != null ? product.getSku() : null)
                .quantity(quantity)
                .customerName(customerName)
                .customerPhone(customerPhone)
                .transferId(transfer.getId())
                .build();
        
        String detailsMessage = String.format("Stok transfer için rezerve edildi: +%s adet (Rezerve=%s) | %s | Depo=%s, Ürün=%s",
                String.valueOf(quantity), String.valueOf(saved.getReservedQuantity()),
                transferInfo, warehouse != null ? warehouse.getName() : "N/A",
                product != null ? product.getName() : "N/A");
        if (isEmanetDepo && customerName != null && !customerName.trim().isEmpty()) {
            detailsMessage += String.format(" | Müşteri: %s", customerName);
        }
        
        auditService.log(AuditAction.STOCK_RESERVE, DomainEntityType.Stock.name(), saved.getId(), username,
                detailsMessage, metadata);
    }

    private void releaseReservedStock(Stock stock, Integer quantity) {
        int currentReserved = stock.getReservedQuantity() != null ? stock.getReservedQuantity() : 0;
        int newReserved = Math.max(0, currentReserved - quantity); // Ensure non-negative
        stock.setReservedQuantity(newReserved);
        stockRepository.save(stock);
    }

    /**
     * Çıkan malı satırdan düşer; eksiye inebilir. Emanet depoda inemez: rezerve alındıktan sonra stok
     * elle azaltılmış olsa bile eksik, başka bir müşterinin malından kapanırdı.
     */
    private void lowerQuantity(Stock stock, int quantity) {
        int before = stock.getQuantity();
        int left = before - quantity;
        if (left < 0 && isConsignment(stock.getWarehouse())) {
            throw new WarehouseManagementException(ErrorCode.INSUFFICIENT_STOCK);
        }
        stock.setQuantity(left);
        receiptShortages.closeOldOnesIfNewlyShort(stock, before);
    }

    private void deductStockDirectly(Stock stock, Integer quantity, StockTransfer transfer) {
        lowerQuantity(stock, quantity);
        Stock saved = stockRepository.save(stock);
        
        // Log stock removal for transfer
        logStockRemovalForTransfer(saved, quantity, transfer, false);
    }

    /**
     * Çıkan malı düşer ve sevkiyatın kendi rezervesini kapatır. Malı siparişin teslimi zaten
     * düştüyse {@code quantity} 0 olabilir; rezerve yine de kapanır. Siparişin payı burada değil,
     * {@link OrderAllocationService#consume} içinde kapanır.
     */
    private void deductStock(Stock stock, int quantity, int ownReservation, boolean wasReserved,
                             StockTransfer transfer) {
        if (ownReservation > 0) releaseReservedStock(stock, ownReservation);
        if (quantity <= 0) return;
        lowerQuantity(stock, quantity);
        logStockRemovalForTransfer(stockRepository.save(stock), quantity, transfer, wasReserved);
    }
    
    private void logStockRemovalForTransfer(Stock stock, Integer quantity, StockTransfer transfer, boolean wasReserved) {
        String username = CurrentUser.usernameOrSystem();
        Warehouse warehouse = stock.getWarehouse();
        Product product = stock.getProduct();
        boolean isEmanetDepo = warehouse != null && warehouse.getWarehouseType() == WarehouseType.EMANET_DEPO;
        String customerName = isEmanetDepo ? stock.getCustomerName() : null;
        String customerPhone = isEmanetDepo ? stock.getCustomerPhone() : null;
        
        // Get customer info from transfer if it's a customer delivery
        String transferCustomerName = null;
        String transferCustomerPhone = null;
        if (transfer.getTransferType() == TransferType.CUSTOMER_DELIVERY) {
            transferCustomerName = transfer.getCustomerFullName();
            transferCustomerPhone = transfer.getCustomerPhone();
        }
        
        // Use transfer customer info if available, otherwise use stock customer info
        String finalCustomerName = transferCustomerName != null ? transferCustomerName : customerName;
        String finalCustomerPhone = transferCustomerPhone != null ? transferCustomerPhone : customerPhone;
        
        String transferInfo = String.format("Transfer #%d", transfer.getId());
        String routeInfo = describeRoute(transfer);
        if (routeInfo != null && !routeInfo.isEmpty()) {
            transferInfo += " - " + routeInfo;
        }
        
        // Build customer delivery message
        String customerDeliveryInfo = "";
        if (transfer.getTransferType() == TransferType.CUSTOMER_DELIVERY && finalCustomerName != null && !finalCustomerName.trim().isEmpty()) {
            customerDeliveryInfo = String.format(" | %s müşterisine teslim edildi", finalCustomerName);
        }
        
        AuditMetadata metadata = AuditMetadata.builder()
                .warehouseId(warehouse != null ? warehouse.getId() : null)
                .warehouseName(warehouse != null ? warehouse.getName() : null)
                .productId(product != null ? product.getId() : null)
                .productName(product != null ? product.getName() : null)
                .productSku(product != null ? product.getSku() : null)
                .quantity(-quantity)
                .customerName(finalCustomerName)
                .customerPhone(finalCustomerPhone)
                .transferId(transfer.getId())
                .build();
        
        String reservedInfo = wasReserved ? " (Rezerve'den çıkarıldı)" : "";
        String detailsMessage = String.format("Stok transfer yoluyla azaltıldı: -%s adet → Yeni=%s%s | %s | Depo=%s, Ürün=%s%s",
                String.valueOf(quantity), String.valueOf(stock.getQuantity()), reservedInfo,
                transferInfo, warehouse != null ? warehouse.getName() : "N/A",
                product != null ? product.getName() : "N/A", customerDeliveryInfo);
        if (isEmanetDepo && customerName != null && !customerName.trim().isEmpty() && transferCustomerName == null) {
            detailsMessage += String.format(" | Emanet Müşteri: %s", customerName);
        }
        
        auditService.log(AuditAction.STOCK_REMOVE, DomainEntityType.Stock.name(), stock.getId(), username,
                detailsMessage, metadata);
    }

    private void addStockToDestination(StockTransfer transfer, List<StockTransferItem> items) {
        if (transfer.getDestinationWarehouse() == null) {
            logger.warn("Destination warehouse missing while adding stock for transfer {}", transfer.getId());
            return;
        }

        for (StockTransferItem item : items) {
            Product product = item.getProduct();
            Optional<Stock> destinationStockOpt = stockRepository.findByProductAndWarehouse(
                    product, transfer.getDestinationWarehouse());

            Stock destinationStock;
            if (destinationStockOpt.isPresent()) {
                destinationStock = destinationStockOpt.get();
                destinationStock.setQuantity(destinationStock.getQuantity() + item.getQuantity());
            } else {
                destinationStock = createNewStock(product, transfer.getDestinationWarehouse(), item.getQuantity());
            }

            stockRepository.save(destinationStock);
        }
    }

    private Stock createNewStock(Product product, Warehouse warehouse, Integer quantity) {
        Stock stock = new Stock();
        stock.setProduct(product);
        stock.setWarehouse(warehouse);
        stock.setQuantity(quantity);
        stock.setMinStockLevel(0);
        stock.setReservedQuantity(0);
        stock.setConsignedQuantity(0);
        return stock;
    }

    private void updateTransferFields(StockTransfer transfer, StockTransfer updatedTransfer) {
        // Blank is skipped here, not just null. The entity used to reject an empty driver name
        // with @NotBlank; that annotation had to go so depot exits could be recorded before the
        // carrier is known, which would otherwise have left this method able to erase a known
        // driver by sending "".
        if (trimToNull(updatedTransfer.getDriverName()) != null) {
            transfer.setDriverName(updatedTransfer.getDriverName().trim());
        }
        if (trimToNull(updatedTransfer.getDriverTcId()) != null) {
            transfer.setDriverTcId(updatedTransfer.getDriverTcId().trim());
        }
        if (trimToNull(updatedTransfer.getDriverPhone()) != null) {
            transfer.setDriverPhone(updatedTransfer.getDriverPhone().trim());
        }
        if (trimToNull(updatedTransfer.getVehiclePlate()) != null) {
            transfer.setVehiclePlate(updatedTransfer.getVehiclePlate().trim());
        }
        if (updatedTransfer.getNotes() != null) {
            transfer.setNotes(updatedTransfer.getNotes());
        }
        if (updatedTransfer.getCustomerFullName() != null) {
            transfer.setCustomerFullName(updatedTransfer.getCustomerFullName());
        }
        if (updatedTransfer.getCustomerPhone() != null) {
            transfer.setCustomerPhone(updatedTransfer.getCustomerPhone());
        }
        if (updatedTransfer.getCustomerAddress() != null) {
            transfer.setCustomerAddress(updatedTransfer.getCustomerAddress());
        }
        if (updatedTransfer.getTransferDate() != null) {
            transfer.setTransferDate(updatedTransfer.getTransferDate());
        }
    }

    private List<StockTransferItem> resolveTransferItems(StockTransfer transfer) {
        List<StockTransferItem> resolved = new ArrayList<>();
        if (transfer.getItems() != null && !transfer.getItems().isEmpty()) {
            for (StockTransferItem item : transfer.getItems()) {
                ValidationUtil.requireNonNull(item.getProduct(), "Product");
                ValidationUtil.requireNonNull(item.getProduct().getId(), "Product ID");
                ValidationUtil.requirePositive(item.getQuantity(), "Quantity");

                Product product = findProductOrThrow(item.getProduct().getId());
                StockTransferItem normalized = new StockTransferItem();
                normalized.setTransfer(transfer);
                normalized.setProduct(product);
                normalized.setQuantity(item.getQuantity());
                normalized.setStockId(item.getStockId());
                normalized.setUntouchedQuantity(item.getUntouchedQuantity());
                resolved.add(normalized);
            }
        } else {
            ValidationUtil.requireNonNull(transfer.getProduct(), "Product");
            ValidationUtil.requireNonNull(transfer.getProduct().getId(), "Product ID");
            ValidationUtil.requirePositive(transfer.getQuantity(), "Quantity");
            Product product = findProductOrThrow(transfer.getProduct().getId());
            StockTransferItem fallback = new StockTransferItem();
            fallback.setTransfer(transfer);
            fallback.setProduct(product);
            fallback.setQuantity(transfer.getQuantity());
            resolved.add(fallback);
        }

        return resolved;
    }

    private List<StockTransferItem> getTransferItemsOrFallback(StockTransfer transfer) {
        if (transfer.getItems() != null && !transfer.getItems().isEmpty()) {
            return transfer.getItems();
        }
        if (transfer.getProduct() == null) {
            return new ArrayList<>();
        }
        StockTransferItem item = new StockTransferItem();
        item.setTransfer(transfer);
        item.setProduct(transfer.getProduct());
        item.setQuantity(transfer.getQuantity());
        List<StockTransferItem> fallback = new ArrayList<>();
        fallback.add(item);
        return fallback;
    }

    private int calculateTotalQuantity(List<StockTransferItem> items) {
        return items.stream()
                .map(StockTransferItem::getQuantity)
                .filter(q -> q != null && q > 0)
                .mapToInt(Integer::intValue)
                .sum();
    }

    private String describeItems(StockTransfer transfer) {
        return describeItems(getTransferItemsOrFallback(transfer));
    }

    private String describeItems(List<StockTransferItem> items) {
        if (items == null || items.isEmpty()) {
            return "Ürün bulunmuyor";
        }
        return items.stream()
                .map(item -> {
                    String productName = item.getProduct() != null ? item.getProduct().getName() : "Ürün";
                    return String.format("%d x %s", item.getQuantity(), productName);
                })
                .collect(Collectors.joining(", "));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> findRecentCustomers(String query) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object[] row : stockTransferRepository.findDistinctCustomers(
                com.warehouse.util.TurkishText.searchPattern(query),
                org.springframework.data.domain.PageRequest.of(0, 15))) {
            Map<String, Object> customer = new LinkedHashMap<>();
            customer.put("name", row[0]);
            customer.put("phone", row[1]);
            customer.put("address", row[2]);
            customer.put("lastDeliveryAt", row[3]);
            customer.put("deliveryCount", ((Number) row[4]).longValue());
            result.add(customer);
        }
        return result;
    }

    /**
     * Malın çıkacağı satırlar. Numarası gönderilen satır o depoda o ürüne ait olmalıdır. Emanet
     * depoda satırı silinmiş kalem için başka satır aranmaz: oradaki mal başka bir müşterinindir.
     * Ürünün orada birden fazla sahibi varsa satır seçilmiş olmalıdır.
     */
    private Map<String, Stock> loadSourceStocks(Warehouse warehouse, List<StockTransferItem> items) {
        Map<String, Stock> result = new LinkedHashMap<>();

        // First resolve items that carry explicit stockId
        for (StockTransferItem item : items) {
            if (item.getStockId() != null) {
                Stock stock = stockService.getStockByIdOrThrow(item.getStockId());
                if (!Objects.equals(stock.getWarehouse().getId(), warehouse.getId())
                        || !Objects.equals(stock.getProduct().getId(), item.getProduct().getId())) {
                    logger.warn("Stock {} does not belong to warehouse {} and product {} for transfer",
                            stock.getId(), warehouse.getId(), item.getProduct().getId());
                    throw new WarehouseManagementException(ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);
                }
                result.put(stockKey(item), stock);
            }
        }

        // Fetch remaining by product for items without stockId
        List<Long> productIds = items.stream()
                .filter(it -> it.getStockId() == null)
                // Kaydedilmiş kalemin emanet satırı baştan sabitlenir; boşsa satır silinmiştir.
                .filter(it -> it.getId() == null || !isConsignment(warehouse))
                .map(it -> it.getProduct().getId())
                .distinct()
                .collect(Collectors.toList());

        if (!productIds.isEmpty()) {
            List<Stock> stockList = stockRepository.findByWarehouseAndProductIds(warehouse, productIds);
            for (Stock stock : stockList) {
                String key = "P" + stock.getProduct().getId();
                if (result.putIfAbsent(key, stock) != null && isConsignment(warehouse)) {
                    throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR,
                            String.format(BusinessMessages.CONSIGNED_ROW_NOT_CHOSEN, stock.getProduct().getName()));
                }
            }
        }

        for (StockTransferItem item : items) {
            String key = stockKey(item);
            if (!result.containsKey(key)) {
                logger.warn("Stock not found in warehouse. productId={}, stockId={}, warehouseId={}", item.getProduct().getId(), item.getStockId(), warehouse.getId());
                throw new WarehouseManagementException(ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);
            }
        }

        return result;
    }

    /**
     * Çıkmış ya da yola konmuş malın kaynak satırları. Müşteri sevkiyatında satır bu arada
     * silinmiş olabilir: o kalem sonuçta yer almaz ve kapanması engellenmez. Depo transferinde
     * eksik satır hatadır, yoksa hedefe karşılıksız mal girerdi.
     */
    private Map<String, Stock> loadRemainingSourceStocks(StockTransfer transfer, List<StockTransferItem> items) {
        Map<String, Stock> result = findRemainingSourceStocks(transfer, items);
        if (isWarehouseTransfer(transfer) && !items.stream().map(this::stockKey).allMatch(result::containsKey)) {
            throw new WarehouseManagementException(ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);
        }
        return result;
    }

    /**
     * Kalemin satırı önce numarasıyla aranır; Stok Ayarları'ndan başka depoya ya da ürüne alınmış
     * olsa da mal o satırdadır. Yalnızca numarası artık olmayan satır silinmiştir ve yerine ürünün o
     * depodaki satırı kullanılır. Emanet depoda kullanılmaz: oradaki öbür satır başka bir müşterinin
     * malıdır.
     */
    private Map<String, Stock> findRemainingSourceStocks(StockTransfer transfer, List<StockTransferItem> items) {
        Map<Long, Stock> byId = stockRepository.findAllById(items.stream()
                        .map(StockTransferItem::getStockId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Stock::getId, row -> row));
        Map<Long, Stock> byProduct = new HashMap<>();
        if (!isConsignment(transfer.getSourceWarehouse())) {
            stockRepository.findByWarehouseAndProductIds(transfer.getSourceWarehouse(),
                            items.stream().map(item -> item.getProduct().getId()).distinct().toList())
                    .forEach(row -> byProduct.putIfAbsent(row.getProduct().getId(), row));
        }
        Map<String, Stock> result = new HashMap<>();
        for (StockTransferItem item : items) {
            Stock row = byId.getOrDefault(item.getStockId(), byProduct.get(item.getProduct().getId()));
            if (row != null) {
                result.put(stockKey(item), row);
            } else {
                logger.warn("Sevkiyat {} ürün {}: kaynak stok satırı silinmiş, stok hareketi yapılmayacak",
                        transfer.getId(), item.getProduct().getId());
            }
        }
        return result;
    }

    private static boolean isConsignment(Warehouse warehouse) {
        return warehouse.getWarehouseType() == WarehouseType.EMANET_DEPO;
    }

    private String stockKey(StockTransferItem item) {
        return item.getStockId() != null
                ? "S" + item.getStockId()
                : "P" + item.getProduct().getId();
    }

    private StockTransfer submitStartApprovalRequest(StockTransfer transfer) {
        if (transfer.getApprovalStatus() == TransferApprovalStatus.PENDING) {
            throw new WarehouseManagementException(ErrorCode.INVALID_TRANSFER_STATUS, "Transfer already awaiting approval");
        }
        String username = CurrentUser.usernameOrSystem();
        transfer.setApprovalStatus(TransferApprovalStatus.PENDING);
        transfer.setApprovalRequestedBy(username);
        transfer.setApprovalRequestedAt(LocalDateTime.now());
        transfer.setApprovalDecisionBy(null);
        transfer.setApprovalDecisionAt(null);
        transfer.setApprovalNote(null);
        StockTransfer saved = stockTransferRepository.save(transfer);
        notificationService.create(buildTransferNotification(
                NotificationMessages.TRANSFER_START_APPROVAL_REQUEST_TITLE,
                String.format("Kullanıcı %s, #%d numaralı transferi başlatmak için onay istedi.", username, saved.getId()),
                saved));
        notifyAdminIfNonAdmin(saved, "için transfer başlatma onayı oluşturdu");
        return saved;
    }

    private Product findProductOrThrow(Long productId) {
        return productRepository.findById(productId)
                .orElseThrow(() -> {
                    logger.warn("Product not found with id: {}", productId);
                    return new WarehouseManagementException(ErrorCode.PRODUCT_NOT_FOUND);
                });
    }

    private Warehouse findWarehouseOrThrow(Long warehouseId) {
        return warehouseRepository.findById(warehouseId)
                .orElseThrow(() -> {
                    logger.warn("Warehouse not found with id: {}", warehouseId);
                    return new WarehouseManagementException(ErrorCode.WAREHOUSE_NOT_FOUND);
                });
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String t = value.trim();
        if (t.isEmpty()) return null;

        // Strip surrounding quotes (including smart quotes) that the chat/tool layer might include.
        t = stripWrappingQuotes(t);

        // Collapse whitespace (e.g., double spaces) to make matching more robust.
        t = t.replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? null : t;
    }

    private static String stripWrappingQuotes(String s) {
        if (s == null) return null;
        String out = s;
        while (out.length() >= 2 && isQuote(out.charAt(0)) && isQuote(out.charAt(out.length() - 1))) {
            out = out.substring(1, out.length() - 1).trim();
        }
        return out;
    }

    private static boolean isQuote(char c) {
        return c == '"' || c == '\''
                || c == '“' || c == '”'
                || c == '‘' || c == '’'
                || c == '`';
    }

    private AuditMetadata buildTransferMetadata(StockTransfer transfer) {
        if (transfer == null) {
            return null;
        }
        Product primaryProduct = resolvePrimaryProduct(transfer);
        Warehouse source = transfer.getSourceWarehouse();
        Warehouse destination = transfer.getDestinationWarehouse();
        Long primaryWarehouseId = source != null ? source.getId() : null;
        String primaryWarehouseName = source != null ? source.getName() : null;

        return AuditMetadata.builder()
                .warehouseId(primaryWarehouseId)
                .warehouseName(primaryWarehouseName)
                .sourceWarehouseId(source != null ? source.getId() : null)
                .sourceWarehouseName(source != null ? source.getName() : null)
                .destinationWarehouseId(destination != null ? destination.getId() : null)
                .destinationWarehouseName(destination != null ? destination.getName() : null)
                .productId(primaryProduct != null ? primaryProduct.getId() : null)
                .productName(primaryProduct != null ? primaryProduct.getName() : null)
                .productSku(primaryProduct != null ? primaryProduct.getSku() : null)
                .quantity(transfer.getQuantity())
                .build();
    }

    private NotificationRequest buildTransferNotification(String title, String message, StockTransfer transfer) {
        Product primaryProduct = resolvePrimaryProduct(transfer);
        Warehouse source = transfer != null ? transfer.getSourceWarehouse() : null;
        Warehouse destination = transfer != null ? transfer.getDestinationWarehouse() : null;
        return NotificationRequest.builder()
                .title(title)
                .message(message)
                .entityType(DomainEntityType.StockTransfer.name())
                .entityId(transfer != null ? transfer.getId() : null)
                .actor(CurrentUser.usernameOrSystem())
                .warehouseId(source != null ? source.getId() : null)
                .warehouseName(source != null ? source.getName() : null)
                .sourceWarehouseId(source != null ? source.getId() : null)
                .sourceWarehouseName(source != null ? source.getName() : null)
                .destinationWarehouseId(destination != null ? destination.getId() : null)
                .destinationWarehouseName(destination != null ? destination.getName() : null)
                .productId(primaryProduct != null ? primaryProduct.getId() : null)
                .productName(primaryProduct != null ? primaryProduct.getName() : null)
                .productSku(primaryProduct != null ? primaryProduct.getSku() : null)
                .quantity(transfer != null ? transfer.getQuantity() : null)
                .build();
    }

    private Product resolvePrimaryProduct(StockTransfer transfer) {
        if (transfer == null) {
            return null;
        }
        if (transfer.getProduct() != null) {
            return transfer.getProduct();
        }
        if (transfer.getItems() != null && !transfer.getItems().isEmpty()) {
            StockTransferItem first = transfer.getItems().get(0);
            return first != null ? first.getProduct() : null;
        }
        return null;
    }

    private static class TransferFilterParams {
        private final TransferStatus status;
        private final TransferType transferType;
        private final Long sourceWarehouseId;
        private final Long destinationWarehouseId;
        private final LocalDateTime startDate;
        private final LocalDateTime endDate;
        private final boolean productNameProvided;
        private final boolean skuProvided;
        private final boolean driverNameProvided;
        private final boolean notesProvided;
        private final boolean customerProvided;
        /** Yalnızca planı olan ve hâlâ kapanmamış teslimatlar. */
        private final boolean scheduledOnly;
        private final String productNamePattern;
        private final String skuPattern;
        private final String driverPattern;
        private final String notesPattern;
        private final String customerNamePattern;
        private final String customerPhonePattern;

        private TransferFilterParams(StockTransferFilter filter) {
            if (filter == null) {
                this.status = null;
                this.transferType = null;
                this.sourceWarehouseId = null;
                this.destinationWarehouseId = null;
                this.startDate = null;
                this.endDate = null;
                this.productNameProvided = false;
                this.skuProvided = false;
                this.driverNameProvided = false;
                this.notesProvided = false;
                this.customerProvided = false;
                this.scheduledOnly = false;
                this.productNamePattern = "%";
                this.skuPattern = "%";
                this.driverPattern = "%";
                this.notesPattern = "%";
                this.customerNamePattern = "%";
                this.customerPhonePattern = "%";
            } else {
                this.status = filter.getStatus();
                this.transferType = filter.getTransferType();
                // Treat 0 / negative IDs as "no filter" to avoid accidental empty results from tool-calls.
                this.sourceWarehouseId = normalizeId(filter.getSourceWarehouseId());
                this.destinationWarehouseId = normalizeId(filter.getDestinationWarehouseId());
                this.startDate = filter.getStartDate();
                this.endDate = filter.getEndDate();
                String productName = normalize(filter.getProductName());
                String sku = normalize(filter.getSku());
                String driverName = normalize(filter.getDriverName());
                String notes = normalize(filter.getNotes());
                String customerQuery = normalize(filter.getCustomerQuery());
                this.productNameProvided = productName != null;
                this.skuProvided = sku != null;
                this.driverNameProvided = driverName != null;
                this.notesProvided = notes != null;
                this.customerProvided = customerQuery != null;
                this.scheduledOnly = filter.isScheduledOnly();
                this.productNamePattern = productNameProvided ? likePattern(productName) : "%";
                this.skuPattern = skuProvided ? likePattern(sku) : "%";
                this.driverPattern = driverNameProvided ? likePattern(driverName) : "%";
                this.notesPattern = notesProvided ? likePattern(notes) : "%";
                String digits = customerQuery != null ? customerQuery.replaceAll("\\D", "") : null;
                boolean digitsProvided = digits != null && digits.length() >= 3;
                this.customerNamePattern = customerProvided ? likePattern(customerQuery) : "%";
                this.customerPhonePattern = digitsProvided ? ("%" + digits + "%") : (customerProvided ? likePattern(customerQuery) : "%");
            }
        }

        private static TransferFilterParams from(StockTransferFilter filter) {
            return new TransferFilterParams(filter);
        }

        private static Long normalizeId(Long id) {
            if (id == null) return null;
            return id > 0 ? id : null;
        }

        /**
         * Patterns are built against the normalised {@code *_search} columns, not the raw text:
         * LOWER() alone leaves "ı" and "i" different, so a record typed "Balli" never matched a
         * search for "Ballı". Folding both sides onto ASCII makes the two spellings equal.
         */
        private static String likePattern(String value) {
            return "%" + com.warehouse.util.TurkishText.normalize(value) + "%";
        }
    }
}

