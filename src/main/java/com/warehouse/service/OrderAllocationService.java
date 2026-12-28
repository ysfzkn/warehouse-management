package com.warehouse.service;

import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.enums.OrderStatus;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.StockRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
    private final StockRepository stocks;

    public OrderAllocationService(OrderStockAllocationRepository allocations, OrderRepository orders,
                                  StockRepository stocks) {
        this.allocations = allocations;
        this.orders = orders;
        this.stocks = stocks;
    }

    /** Bir stok satırından ayrılan adet. */
    public record AllocationLine(Long productId, Long stockId, Long warehouseId, int quantity) {}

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
     */
    @Transactional
    public List<OrderStockAllocation> openAllocations(Order order) {
        if (HOLDS_STOCK.contains(order.getStatus())) {
            createMissingAllocations(order.getId());
        }
        return allocations.findByOrderId(order.getId()).stream()
            .filter(share -> share.remaining() > 0)
            .toList();
    }

    private void createMissingAllocations(Long orderId) {
        if (allocations.findItemsWithoutAllocations(orderId).isEmpty()) return;
        // Aynı eski siparişi aynı anda okuyan iki işlem payı iki kez yazmasın: sipariş
        // kilitlendikten sonra eksik kalemlere yeniden bakılır.
        orders.findByIdForUpdate(orderId);
        for (OrderItem item : allocations.findItemsWithoutAllocations(orderId)) {
            List<AllocationLine> fromSnapshot = snapshotLines(item);
            if (fromSnapshot.isEmpty()) {
                save(item, singleRowLine(item), true);
            } else {
                save(item, fromSnapshot, false);
            }
        }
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
