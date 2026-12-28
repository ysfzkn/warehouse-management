package com.warehouse.service;

import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockEvent;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.StockEventSource;
import com.warehouse.enums.StockEventType;
import com.warehouse.repository.OrderItemRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.StockEventRepository;
import com.warehouse.repository.StockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Siparişin hangi stok satırından kaç adet ayırdığının tek kaydı.
 *
 * <p>Kalemin {@code stockId} alanı tek satır gösterebildiği için birden çok depodan ayrılan
 * siparişin öbür depolardaki rezervesi teslimde ve iptalde sahipsiz kalıyordu.</p>
 */
@Service
public class OrderAllocationService {

    /** Kalem snapshot'ında setin üye payları. */
    public static final String SNAPSHOT_RESERVED_MEMBERS = "reservedMembers";
    /** Kalem snapshot'ında elle siparişin payları. */
    public static final String SNAPSHOT_ALLOCATIONS = "allocations";

    private static final Logger logger = LoggerFactory.getLogger(OrderAllocationService.class);

    /** Rezervesi hâlâ duran durumlar. Kapanmış eski siparişe pay üretmek stoğu yeniden oynatırdı. */
    private static final Set<OrderStatus> HOLDS_STOCK = EnumSet.of(
        OrderStatus.PENDING_PAYMENT, OrderStatus.PAID, OrderStatus.PREPARING, OrderStatus.SHIPPED);

    private final OrderStockAllocationRepository allocations;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final OrderStatusHistoryRepository statusHistory;
    private final StockRepository stocks;
    private final StockEventRepository stockEvents;

    public OrderAllocationService(OrderStockAllocationRepository allocations, OrderRepository orders,
                                  OrderItemRepository orderItems, OrderStatusHistoryRepository statusHistory,
                                  StockRepository stocks, StockEventRepository stockEvents) {
        this.allocations = allocations;
        this.orders = orders;
        this.orderItems = orderItems;
        this.statusHistory = statusHistory;
        this.stocks = stocks;
        this.stockEvents = stockEvents;
    }

    /** Bir stok satırından ayrılan adet. */
    public record AllocationLine(Long productId, Long stockId, Long warehouseId, int quantity) {}

    /** Kalemin yeniden ayrılması gereken adetleri, ürün numarasıyla. */
    private record MissingUnits(OrderItem item, Map<Long, Integer> byProduct) {}

    /** Rezervasyonun dağılımını kaydeder. Kalemin veritabanı numarası olmalıdır. */
    @Transactional
    public void record(OrderItem savedItem, List<AllocationLine> lines) {
        save(savedItem, lines, false);
    }

    /**
     * Siparişin stokta hâlâ ayrılmış duran payları.
     *
     * <p>Pay kaydı tutulmadan önce açılmış siparişin payları ilk okumada yazılır; bu yüzden
     * salt okunur işlemden çağrılamaz.</p>
     *
     * <p>Siparişi kapatan çağıran durumu değiştirmeden önce çağırmalıdır: kapanmış eski sipariş
     * pay üretmez ve rezervesi sahipsiz kalır.</p>
     */
    @Transactional
    public List<OrderStockAllocation> openAllocations(Order order) {
        createMissingAllocations(order.getId());
        return allocations.findByOrderId(order.getId()).stream()
            .filter(share -> share.remaining() > 0)
            .toList();
    }

    /**
     * Kalan payları satışa çevirir: her payın stoğu ve rezervesi kendi satırından düşer.
     *
     * <p>Sipariş durumu değişmeden önce çağrılır ({@link #openAllocations}).</p>
     */
    @Transactional
    public void deliverRemaining(Order order) {
        orders.findByIdForUpdate(order.getId());
        List<OrderStockAllocation> open = openAllocations(order);
        Map<Long, Stock> rows = lockRows(open);
        for (OrderStockAllocation share : open) {
            int units = share.remaining();
            share.setShippedQuantity(share.getShippedQuantity() + units);
            rowOf(share, rows).ifPresent(stock -> {
                int oldQuantity = stock.getQuantity();
                stock.setQuantity(Math.max(0, oldQuantity - units));
                stock.setReservedQuantity(Math.max(0, reservedOf(stock) - units));
                logEvent(order, StockEventType.QUANTITY_CHANGED, share.getProductId(), stock.getId(),
                    oldQuantity, stock.getQuantity(), "teslim edildi (" + units + " adet)");
            });
        }
        stocks.saveAll(rows.values());
        allocations.saveAll(open);
        for (OrderItem item : untrackedItems(order)) {
            logEvent(order, StockEventType.QUANTITY_CHANGED, item.getProduct().getId(), null,
                item.getQuantity(), 0, "teslim edildi (" + item.getQuantity() + " adet, stok kaydı yok)");
        }
    }

    /**
     * Kalan payları siparişten çözer; mal rafta kalır, rezerve kalkar.
     *
     * <p>Sipariş durumu değişmeden önce çağrılır ({@link #openAllocations}).</p>
     *
     * @param reason stok hareketinde görünen kısa neden, örneğin "iptal"
     */
    @Transactional
    public void releaseRemaining(Order order, String reason) {
        orders.findByIdForUpdate(order.getId());
        List<OrderStockAllocation> open = openAllocations(order);
        Map<Long, Stock> rows = lockRows(open);
        for (OrderStockAllocation share : open) {
            int units = share.remaining();
            share.setReleasedQuantity(share.getReleasedQuantity() + units);
            rowOf(share, rows).ifPresent(stock -> {
                int oldReserved = reservedOf(stock);
                stock.setReservedQuantity(Math.max(0, oldReserved - units));
                logEvent(order, StockEventType.RELEASED, share.getProductId(), stock.getId(),
                    oldReserved, stock.getReservedQuantity(), reason + " — " + units + " adet serbest");
            });
        }
        stocks.saveAll(rows.values());
        allocations.saveAll(open);
        for (OrderItem item : untrackedItems(order)) {
            logEvent(order, StockEventType.RELEASED, item.getProduct().getId(), null, item.getQuantity(), 0,
                reason + " — " + item.getQuantity() + " adet serbest (stok kaydı yok)");
        }
    }

    /**
     * Serbest bırakılmış siparişin malını yeniden ayırır. Hâlâ ayrılmış ya da çıkmış adetler
     * ikinci kez ayrılmaz.
     *
     * @return stok yetmiyorsa {@code false}; bu durumda hiçbir şey değişmez
     */
    @Transactional
    public boolean reserveAgain(Order order) {
        orders.findByIdForUpdate(order.getId());
        createMissingAllocations(order.getId());
        List<MissingUnits> missingUnits = findMissingUnits(order.getId());
        Map<Long, Integer> needed = new HashMap<>();
        missingUnits.forEach(missing -> missing.byProduct().forEach((productId, quantity) ->
            needed.merge(productId, quantity, Integer::sum)));
        if (needed.isEmpty()) return true;

        // Önce bütün ürünler yetiyor mu bakılır; yarısı ayrılmış sipariş bırakılmaz.
        Map<Long, List<Stock>> rowsByProduct = lockAvailableRows(needed.keySet());
        boolean enough = needed.entrySet().stream().allMatch(need ->
            rowsByProduct.getOrDefault(need.getKey(), List.of()).stream()
                .mapToInt(Stock::getAvailableQuantity).sum() >= need.getValue());
        if (!enough) return false;

        for (MissingUnits missing : missingUnits) {
            List<AllocationLine> lines = new ArrayList<>();
            missing.byProduct().forEach((productId, quantity) ->
                lines.addAll(reserve(order, productId, quantity, rowsByProduct.get(productId))));
            record(missing.item(), lines);
        }
        return true;
    }

    private List<AllocationLine> reserve(Order order, Long productId, int quantity, List<Stock> rows) {
        List<AllocationLine> lines = new ArrayList<>();
        int remaining = quantity;
        for (Stock stock : rows) {
            int units = Math.min(remaining, stock.getAvailableQuantity());
            if (units <= 0) continue;
            int oldReserved = reservedOf(stock);
            stock.setReservedQuantity(oldReserved + units);
            stocks.save(stock);
            logEvent(order, StockEventType.RESERVED, productId, stock.getId(),
                oldReserved, stock.getReservedQuantity(), "yeniden rezervasyonu (" + units + " adet)");
            lines.add(new AllocationLine(productId, stock.getId(), stock.getWarehouse().getId(), units));
            remaining -= units;
        }
        return lines;
    }

    /** Sipariş edilip de ne ayrılmış ne çıkmış olan adetler. */
    private List<MissingUnits> findMissingUnits(Long orderId) {
        Map<Long, List<OrderStockAllocation>> sharesByItem = allocations.findByOrderId(orderId).stream()
            .collect(Collectors.groupingBy(share -> share.getOrderItem().getId()));
        List<MissingUnits> result = new ArrayList<>();
        for (OrderItem item : orderItems.findByOrderId(orderId)) {
            Map<Long, Integer> missing = orderedUnits(item);
            for (OrderStockAllocation share : sharesByItem.getOrDefault(item.getId(), List.of())) {
                missing.computeIfPresent(share.getProductId(), (productId, quantity) ->
                    quantity - (share.getQuantity() - share.getReleasedQuantity()));
            }
            missing.values().removeIf(quantity -> quantity <= 0);
            if (!missing.isEmpty()) result.add(new MissingUnits(item, missing));
        }
        return result;
    }

    /** Kalemin ürün başına adedi. Setin üyeleri değişmiş olabilir; sipariş anındaki snapshot geçerlidir. */
    private Map<Long, Integer> orderedUnits(OrderItem item) {
        Map<Long, Integer> units = new LinkedHashMap<>();
        if (hasBundleMembers(item)
                && item.getProductSnapshot().get(SNAPSHOT_RESERVED_MEMBERS) instanceof List<?> members) {
            for (Object member : members) {
                if (!(member instanceof Map<?, ?> values)) continue;
                Long productId = toLong(values.get("productId"));
                Long quantity = toLong(values.get("quantity"));
                if (productId != null && quantity != null) {
                    units.merge(productId, quantity.intValue(), Integer::sum);
                }
            }
        }
        if (units.isEmpty()) units.put(item.getProduct().getId(), item.getQuantity());
        return units;
    }

    private static boolean hasBundleMembers(OrderItem item) {
        return item.getProductSnapshot() != null
            && item.getProductSnapshot().containsKey(SNAPSHOT_RESERVED_MEMBERS);
    }

    private Map<Long, List<Stock>> lockAvailableRows(Collection<Long> productIds) {
        // Kilit numara sırasıyla alınır, dağıtım ödeme adımındaki gibi en dolu satırdan başlar.
        return stocks.findAllByProductForUpdate(productIds).stream()
            .filter(stock -> stock.getAvailableQuantity() > 0)
            .sorted(Comparator.comparing(Stock::getAvailableQuantity).reversed())
            .collect(Collectors.groupingBy(stock -> stock.getProduct().getId()));
    }

    private Map<Long, Stock> lockRows(List<OrderStockAllocation> shares) {
        if (shares.isEmpty()) return Map.of();
        Set<Long> stockIds = shares.stream().map(OrderStockAllocation::getStockId).collect(Collectors.toSet());
        return stocks.findAllByIdForUpdate(stockIds).stream()
            .collect(Collectors.toMap(Stock::getId, stock -> stock));
    }

    private Optional<Stock> rowOf(OrderStockAllocation share, Map<Long, Stock> rows) {
        Stock stock = rows.get(share.getStockId());
        if (stock == null) {
            logger.warn("Sipariş payı {} silinmiş stok satırını ({}) gösteriyor; pay stoksuz kapatıldı",
                share.getId(), share.getStockId());
        }
        return Optional.ofNullable(stock);
    }

    /** Hiçbir stok satırı bulunamayan kalemler; hareket kaydında iz bıraksınlar diye. */
    private List<OrderItem> untrackedItems(Order order) {
        List<OrderItem> untracked = allocations.findItemsWithoutAllocations(order.getId());
        return untracked.isEmpty() || !holdsStock(order.getId()) ? List.of() : untracked;
    }

    private void logEvent(Order order, StockEventType type, Long productId, Long stockId,
                          int oldValue, int newValue, String detail) {
        StockEvent event = new StockEvent();
        event.setStockId(stockId);
        event.setProductId(productId);
        event.setEventType(type);
        event.setOldValue(oldValue);
        event.setNewValue(newValue);
        event.setSource(StockEventSource.ORDER);
        event.setSourceDetail("Sipariş #" + order.getOrderNumber() + " " + detail);
        event.setOrderNumber(order.getOrderNumber());
        stockEvents.save(event);
    }

    private static int reservedOf(Stock stock) {
        return stock.getReservedQuantity() == null ? 0 : stock.getReservedQuantity();
    }

    private void createMissingAllocations(Long orderId) {
        if (allocations.findItemsWithoutAllocations(orderId).isEmpty()) return;
        // Aynı eski siparişi aynı anda okuyan iki işlem payı iki kez yazmasın: sipariş
        // kilitlendikten sonra eksik kalemlere yeniden bakılır.
        orders.findByIdForUpdate(orderId);
        if (!holdsStock(orderId)) return;
        for (OrderItem item : allocations.findItemsWithoutAllocations(orderId)) {
            List<AllocationLine> fromSnapshot = snapshotLines(item);
            if (fromSnapshot.isEmpty()) {
                saveSingleRow(item);
            } else {
                warnAboutMissingUnits(item, fromSnapshot);
                save(item, fromSnapshot, false);
            }
        }
    }

    private void saveSingleRow(OrderItem item) {
        List<AllocationLine> singleRow = singleRowLine(item);
        if (singleRow.isEmpty()) {
            logger.warn("Sipariş kalemi {} için stok satırı bulunamadı, pay üretilmedi", item.getId());
        }
        save(item, singleRow, true);
    }

    /** Set üyelerinin toplamı kalem adedinden farklı olur; bu yüzden yalnızca setsiz kaleme bakılır. */
    private void warnAboutMissingUnits(OrderItem item, List<AllocationLine> lines) {
        if (hasBundleMembers(item)) return;
        int missing = item.getQuantity() - lines.stream().mapToInt(AllocationLine::quantity).sum();
        if (missing > 0) {
            logger.warn("Sipariş kalemi {} snapshot'ı eksik okundu: {} adedin payı bilinmiyor",
                item.getId(), missing);
        }
    }

    /**
     * Rezerve hâlâ duruyor mu? Durum veritabanından okunur; çağıranın elindeki nesne, araya giren
     * bir iptalden ya da teslimden önce yüklenmiş olabilir.
     */
    private boolean holdsStock(Long orderId) {
        OrderStatus status = orders.findStatusById(orderId).orElse(null);
        if (status == OrderStatus.RETURN_REQUESTED) {
            // Kargodayken de iade istenebiliyor; mal ancak bir kez teslim edildiyse stoktan düşmüştür.
            return !statusHistory.existsByOrderIdAndNewStatus(orderId, OrderStatus.DELIVERED.name());
        }
        return status != null && HOLDS_STOCK.contains(status);
    }

    private void save(OrderItem item, List<AllocationLine> lines, boolean legacy) {
        List<OrderStockAllocation> shares = new ArrayList<>();
        for (AllocationLine line : lines) {
            OrderStockAllocation share = new OrderStockAllocation();
            share.setOrderItem(item);
            share.setProductId(line.productId());
            share.setStockId(line.stockId());
            share.setWarehouseId(line.warehouseId());
            share.setQuantity(line.quantity());
            share.setLegacy(legacy);
            shares.add(share);
        }
        allocations.saveAll(shares);
    }

    private List<AllocationLine> snapshotLines(OrderItem item) {
        Map<String, Object> snapshot = item.getProductSnapshot();
        if (snapshot == null) return List.of();
        Object stored = snapshot.containsKey(SNAPSHOT_RESERVED_MEMBERS)
            ? snapshot.get(SNAPSHOT_RESERVED_MEMBERS) : snapshot.get(SNAPSHOT_ALLOCATIONS);
        if (!(stored instanceof List<?> entries)) return List.of();

        List<AllocationLine> lines = new ArrayList<>();
        for (Object entry : entries) {
            snapshotLine(item, entry).ifPresentOrElse(lines::add, () ->
                logger.warn("Sipariş kalemi {} snapshot'ında okunamayan pay atlandı: {}", item.getId(), entry));
        }
        return lines;
    }

    private Optional<AllocationLine> snapshotLine(OrderItem item, Object entry) {
        if (!(entry instanceof Map<?, ?> values)) return Optional.empty();
        // Elle siparişin payları ürün numarası taşımıyor; ürün kalemin kendisi.
        Long storedProductId = toLong(values.get("productId"));
        Long productId = storedProductId != null ? storedProductId : item.getProduct().getId();
        return line(productId, toLong(values.get("stockId")), toLong(values.get("warehouseId")),
            toLong(values.get("quantity")));
    }

    private List<AllocationLine> singleRowLine(OrderItem item) {
        return line(item.getProduct().getId(), item.getStockId(), item.getWarehouseId(),
            item.getQuantity().longValue()).stream().toList();
    }

    private Optional<AllocationLine> line(Long productId, Long stockId, Long warehouseId, Long quantity) {
        if (stockId == null || quantity == null || quantity <= 0 || quantity > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        Long knownWarehouseId = warehouseId != null ? warehouseId
            : stocks.findById(stockId).map(stock -> stock.getWarehouse().getId()).orElse(null);
        // Deposu da stok satırı da bilinmiyorsa serbest bırakılacak bir rezerve de kalmamıştır.
        if (knownWarehouseId == null) return Optional.empty();
        return Optional.of(new AllocationLine(productId, stockId, knownWarehouseId, quantity.intValue()));
    }

    /** JSON'dan dönen sayı yazıldığı tipte gelmeyebilir; okunamayan değer {@code null} olur. */
    private static Long toLong(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (!(value instanceof String text)) return null;
        try {
            return Long.valueOf(text.trim());
        } catch (NumberFormatException e) {
            // Bozuk satırı çağıran, kalem numarasıyla birlikte log'luyor.
            return null;
        }
    }
}
