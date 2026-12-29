package com.warehouse.service;

import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockEvent;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.StockEventSource;
import com.warehouse.enums.StockEventType;
import com.warehouse.enums.WarehouseType;
import com.warehouse.repository.OrderItemRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.StockEventRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.StockTransferItemRepository;
import com.warehouse.repository.StockTransferItemRepository.ShippedForOrder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

    /** Sipariş durumunu sevkiyatın değiştirdiğini gösteren geçmiş kaynağı. */
    public static final String SHIPMENT_SOURCE = "STOCK_TRANSFER";

    private static final Logger logger = LoggerFactory.getLogger(OrderAllocationService.class);

    /** Rezervesi hâlâ duran durumlar. Kapanmış eski siparişe pay üretmek stoğu yeniden oynatırdı. */
    private static final Set<OrderStatus> HOLDS_STOCK = EnumSet.of(
        OrderStatus.PENDING_PAYMENT, OrderStatus.PAID, OrderStatus.PREPARING, OrderStatus.SHIPPED);

    /** Pay kaydından önce bu durumlara gelmiş siparişin payı geçmişinden kurulur. */
    private static final Set<OrderStatus> PAST_DELIVERY = EnumSet.of(
        OrderStatus.DELIVERED, OrderStatus.RETURN_REQUESTED, OrderStatus.RETURNED, OrderStatus.REFUNDED);

    /** Artık mal beklemeyen durumlar: geri gelen adet bu siparişlere yeniden ayrılmaz. */
    private static final Set<OrderStatus> WAITS_FOR_NOTHING = EnumSet.of(
        OrderStatus.CANCELLED, OrderStatus.RETURNED, OrderStatus.REFUNDED);

    private final OrderStockAllocationRepository allocations;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final OrderStatusHistoryRepository statusHistory;
    private final StockRepository stocks;
    private final StockEventRepository stockEvents;
    private final StockTransferItemRepository shipmentItems;
    private final ReceiptShortages receiptShortages;

    public OrderAllocationService(OrderStockAllocationRepository allocations, OrderRepository orders,
                                  OrderItemRepository orderItems, OrderStatusHistoryRepository statusHistory,
                                  StockRepository stocks, StockEventRepository stockEvents,
                                  StockTransferItemRepository shipmentItems,
                                  ReceiptShortages receiptShortages) {
        this.allocations = allocations;
        this.orders = orders;
        this.orderItems = orderItems;
        this.statusHistory = statusHistory;
        this.stocks = stocks;
        this.stockEvents = stockEvents;
        this.shipmentItems = shipmentItems;
        this.receiptShortages = receiptShortages;
    }

    /** Bir stok satırından ayrılan adet. */
    public record AllocationLine(Long productId, Long stockId, Long warehouseId, int quantity) {}

    /** Bir siparişten makbuza bağlanabilecek adet, depo başına. */
    public record LinkableUnits(Long orderId, Long productId, Long warehouseId, int units) {}

    private record OrderProduct(Long orderId, Long productId) {}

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
        return openShares(order.getId());
    }

    private List<OrderStockAllocation> openShares(Long orderId) {
        createMissingAllocations(orderId);
        return allocations.findByOrderId(orderId).stream()
            .filter(share -> share.remaining() > 0)
            .toList();
    }

    /**
     * Bu ürünleri ayırmış bütün siparişlerin açık payları.
     *
     * <p>{@link #openAllocations} yönteminden farkı yalnızca okumasıdır: payı henüz yazılmamış
     * eski siparişin payı hesaplanır ama kaydedilmez. Böylece bir ekranı açmak ne siparişi
     * kilitler ne de satışı bekletir.</p>
     */
    @Transactional(readOnly = true)
    public List<OrderStockAllocation> viewOpenSharesOfProducts(Collection<Long> productIds) {
        if (productIds.isEmpty()) return List.of();
        Set<Long> wanted = new HashSet<>(productIds);
        return withUnrecorded(allocations.findOpenByProductIds(wanted),
            share -> wanted.contains(share.getProductId()));
    }

    /** {@link #viewOpenSharesOfProducts} gibi, bu stok satırlarında duran paylar. */
    @Transactional(readOnly = true)
    public List<OrderStockAllocation> viewOpenSharesOnRows(Collection<Long> stockIds) {
        if (stockIds.isEmpty()) return List.of();
        Set<Long> wanted = new HashSet<>(stockIds);
        return withUnrecorded(allocations.findOpenByStockIds(wanted),
            share -> wanted.contains(share.getStockId()));
    }

    /** {@link #viewOpenSharesOfProducts} gibi, tek siparişin bütün ürünleri. */
    @Transactional(readOnly = true)
    public List<OrderStockAllocation> viewOpenSharesOfOrder(Long orderId) {
        List<OrderStockAllocation> recorded = allocations.findByOrderIds(List.of(orderId)).stream()
            .filter(share -> share.remaining() > 0).toList();
        return withUnrecorded(recorded, share -> orderIdOf(share).equals(orderId));
    }

    private List<OrderStockAllocation> withUnrecorded(List<OrderStockAllocation> recorded,
                                                      Predicate<OrderStockAllocation> wanted) {
        List<OrderStockAllocation> result = new ArrayList<>(recorded);
        for (OrderItem item : orderItems.findHoldingStockWithoutAllocations(HOLDS_STOCK)) {
            List<AllocationLine> fromSnapshot = snapshotLines(item);
            (fromSnapshot.isEmpty() ? singleRowLine(item) : fromSnapshot).stream()
                .map(line -> newShare(item, line)).filter(wanted).forEach(result::add);
        }
        return result;
    }

    /**
     * {@link #claimable} kuralının toplu hâli: açık paylardan, yoldaki sevkiyatlara söz verilmiş
     * adetler düşülür. Paylar siparişin o üründeki bütün açık payları olmalıdır.
     */
    @Transactional(readOnly = true)
    public List<LinkableUnits> claimableUnits(List<OrderStockAllocation> openShares) {
        if (openShares.isEmpty()) return List.of();
        return uncoveredUnits(openShares, OrderStockAllocation::remaining,
            shipmentItems.findOpenClaimsOnTheRoad(orderIdsOf(openShares)));
    }

    /**
     * Teslim edilmiş siparişlere sonradan bağlanabilecek adet: siparişin tesliminde stoktan
     * düşmüş ama hiçbir sevkiyata yazılmamış olan ({@link #deliveredWithoutShipment}) ve varsa
     * hâlâ açık duran pay.
     *
     * <p>Yoldaki sevkiyata söz verilen adet ikisinin toplamından düşer: plan açıkken panelden
     * teslim edilen siparişin sözü artık açık payda değil, teslimle çıkmış adettedir. Düşülmeseydi
     * aynı mal ikinci bir makbuza da bağlanır, plan kapanırken stoktan yeniden düşerdi.</p>
     *
     * <p>Pay kaydından önce teslim edilmiş siparişin payı burada bir kez yazılır; bunun için
     * yalnızca o sipariş kilitlenir, stok satırları kilitlenmez.</p>
     */
    @Transactional
    public List<LinkableUnits> deliveredUnits(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return List.of();
        recordPastShares(orderIds);
        // Önce yoldakiler okunur: arada kapanan plan iki listede de görünür, ikisinden de kaçmaz.
        List<ShippedForOrder> covered = new ArrayList<>(shipmentItems.findClaimsOnTheRoad(orderIds));
        covered.addAll(shipmentItems.findDeliveredByShipments(orderIds));
        return uncoveredUnits(allocations.findByOrderIds(orderIds),
            share -> share.remaining() + share.getShippedQuantity(), covered);
    }

    /**
     * Pay kaydından önce teslim edilmiş siparişlerin payını bir kez yazar. Yalnızca o siparişler,
     * numara sırasıyla kilitlenir; stok satırları kilitlenmez.
     */
    @Transactional
    public void recordPastShares(Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return;
        for (Long orderId : new TreeSet<>(allocations.findOrderIdsWithUnrecordedItems(orderIds))) {
            if (orders.findByIdForUpdate(orderId).isPresent()) recordPastShipments(orderId);
        }
    }

    /**
     * {@link #recordPastShares} gibi, bu ürünleri içeren ve sevkiyatla teslim edilmiş siparişler
     * için. Panelden teslim edilenlere bakılmaz: onların bekleyen malı olmaz.
     */
    @Transactional
    public void recordPastSharesOfProducts(Collection<Long> productIds) {
        if (productIds.isEmpty()) return;
        recordPastShares(allocations.findUnrecordedOrdersDeliveredByShipment(productIds));
    }

    /** Payların {@code units} ile sayılan adetlerinden sevkiyatlara yazılmış olanlar düşülünce kalan. */
    private static List<LinkableUnits> uncoveredUnits(List<OrderStockAllocation> shares,
                                                      ToIntFunction<OrderStockAllocation> units,
                                                      List<ShippedForOrder> onShipments) {
        Map<OrderProduct, List<ShippedForOrder>> covered = byOrderProduct(onShipments);
        List<LinkableUnits> result = new ArrayList<>();
        sharesByOrderProduct(shares).forEach((key, ofProduct) -> {
            List<ShippedForOrder> coveredHere = covered.getOrDefault(key, List.of());
            Map<Long, Integer> freeByRow = unitsByRow(ofProduct, units);
            int total = freeByRow.values().stream().mapToInt(Integer::intValue).sum() - shippedUnits(coveredHere);
            coveredHere.stream().filter(line -> line.getStockId() != null)
                .forEach(line -> freeByRow.merge(line.getStockId(), -line.getUnits(), Integer::sum));
            result.addAll(perWarehouse(key, ofProduct, freeByRow, total));
        });
        return result;
    }

    /** {@code total} adedi satırlardaki sınırları aşmadan dağıtır ve depo başına toplar. */
    private static List<LinkableUnits> perWarehouse(OrderProduct key, List<OrderStockAllocation> shares,
                                                    Map<Long, Integer> unitsByRow, int total) {
        Map<Long, Long> warehouseByRow = new LinkedHashMap<>();
        shares.forEach(share -> warehouseByRow.putIfAbsent(share.getStockId(), share.getWarehouseId()));
        Map<Long, Integer> byWarehouse = new LinkedHashMap<>();
        int left = total;
        for (Map.Entry<Long, Long> row : warehouseByRow.entrySet()) {
            int units = Math.min(left, unitsByRow.get(row.getKey()));
            if (units <= 0) continue;
            byWarehouse.merge(row.getValue(), units, Integer::sum);
            left -= units;
        }
        return byWarehouse.entrySet().stream().map(entry ->
            new LinkableUnits(key.orderId(), key.productId(), entry.getKey(), entry.getValue())).toList();
    }

    private static Map<Long, Integer> unitsByRow(List<OrderStockAllocation> shares,
                                                 ToIntFunction<OrderStockAllocation> units) {
        Map<Long, Integer> byRow = new HashMap<>();
        shares.forEach(share -> byRow.merge(share.getStockId(), units.applyAsInt(share), Integer::sum));
        return byRow;
    }

    private static Map<OrderProduct, List<OrderStockAllocation>> sharesByOrderProduct(
            List<OrderStockAllocation> shares) {
        return shares.stream().collect(Collectors.groupingBy(
            share -> new OrderProduct(orderIdOf(share), share.getProductId()),
            LinkedHashMap::new, Collectors.toList()));
    }

    private static Map<OrderProduct, List<ShippedForOrder>> byOrderProduct(List<ShippedForOrder> shipped) {
        return shipped.stream().collect(Collectors.groupingBy(
            line -> new OrderProduct(line.getOrderId(), line.getProductId())));
    }

    private static int shippedUnits(List<ShippedForOrder> shipped) {
        return shipped.stream().mapToInt(ShippedForOrder::getUnits).sum();
    }

    private static Set<Long> orderIdsOf(List<OrderStockAllocation> shares) {
        return shares.stream().map(OrderAllocationService::orderIdOf).collect(Collectors.toSet());
    }

    private static Long orderIdOf(OrderStockAllocation share) {
        return share.getOrderItem().getOrder().getId();
    }

    /**
     * Bağlı sevkiyatın stok okumadan önceki tek kilit adımı: önce sipariş, sonra sevkiyatın ve
     * payların bütün satırları numara sırasıyla. Satırlar parça parça kilitlenseydi iki sevkiyat
     * birbirini bekleyebilirdi. Çıkmış sevkiyatların satırları da kilitlenir: biri silinince boşalan
     * adet öbürünün satırına dönebilir.
     */
    @Transactional
    public void lockForShipment(Long orderId, Collection<Long> sourceStockIds) {
        if (orders.findByIdForUpdate(orderId).isEmpty()) return;
        createMissingAllocations(orderId);
        recordPastShipments(orderId);
        List<OrderStockAllocation> open = openShares(orderId);

        Set<Long> stockIds = new TreeSet<>(sourceStockIds);
        open.forEach(share -> stockIds.add(share.getStockId()));
        Stream.concat(shipmentItems.findOnTheRoadByOrderId(orderId).stream(),
                shipmentItems.findCompletedByOrderId(orderId).stream())
            .map(StockTransferItem::getStockId).filter(Objects::nonNull).forEach(stockIds::add);
        if (!stockIds.isEmpty()) stocks.findAllByIdForUpdate(stockIds);
    }

    /**
     * Bir sevkiyatın siparişten karşılayabileceği adet: açık kalan pay eksi, başka yoldaki
     * sevkiyatların sahiplendiği.
     *
     * @param excludingTransferId sahiplendiği adet sayılmayacak sevkiyat; yoksa {@code null}
     */
    @Transactional
    public int claimable(Long orderId, Long productId, Long excludingTransferId) {
        if (orders.findByIdForUpdate(orderId).isEmpty()) return 0;
        return Math.max(0, unitsOf(openShares(orderId, productId))
            - promisedUnits(onTheRoad(orderId, productId, excludingTransferId)));
    }

    /**
     * Bu ürünlerden siparişe bağlanabilecek en az bir adet var mı? Pay kaydından önce teslim
     * edilmiş siparişin payı önce yazılır. Siparişi kilitler, stok satırlarını kilitlemez.
     */
    @Transactional
    public boolean hasClaimable(Long orderId, Collection<Long> productIds) {
        if (orders.findByIdForUpdate(orderId).isEmpty()) return false;
        recordPastShipments(orderId);
        return productIds.stream().distinct().anyMatch(productId -> claimable(orderId, productId, null) > 0);
    }

    /**
     * Teslim edilmiş siparişin, bu ürünlerden hiçbir sevkiyata yazılmamış en az bir adedi var mı?
     * Elle fiş, malı panelden ya da kargodan teslimde stoktan düşmüş siparişe de bağlanabilir.
     */
    @Transactional
    public boolean hasDeliveredUnits(Collection<Long> orderIds, Collection<Long> productIds) {
        return deliveredUnits(orderIds).stream().anyMatch(units -> productIds.contains(units.productId()));
    }

    /** {@link #claimable} adedinin bu satırda ayrılmış duran kısmı; başka depodaki pay burada mal sayılmaz. */
    @Transactional
    public int claimableOnRow(Long orderId, Long productId, Long stockId) {
        int claimable = claimable(orderId, productId, null);
        return Math.min(claimable, Math.max(0, freeByRow(orderId, productId).getOrDefault(stockId, 0)));
    }

    /**
     * Yola çıkan malın payını sahiplenir ve malın çıkacağı satıra taşır. Pay eski deposunda
     * kalsaydı bu satırdaki mal, sevkiyat kapanana kadar başkasına satılabilirdi.
     *
     * @return sahiplenilen adet; çağıran bunu kalemin {@code orderQuantity} alanına yazar
     */
    @Transactional
    public int claimForShipment(Order order, Long productId, Stock row, int quantity) {
        int claimed = Math.min(quantity, claimable(order.getId(), productId, null));
        if (claimed <= 0) return 0;
        Map<Long, Integer> freeByRow = freeByRow(order.getId(), productId);
        int toMove = claimed - Math.max(0, Math.min(claimed, freeByRow.getOrDefault(row.getId(), 0)));
        if (toMove <= 0) return claimed;
        List<OrderStockAllocation> elsewhere = openShares(order.getId(), productId).stream()
            .filter(share -> !share.getStockId().equals(row.getId())).toList();
        Map<Long, Stock> rows = lockRows(elsewhere);
        for (OrderStockAllocation share : elsewhere) {
            int units = Math.min(Math.min(toMove, share.remaining()), freeByRow.get(share.getStockId()));
            if (units <= 0) continue;
            freeByRow.merge(share.getStockId(), -units, Integer::sum);
            toMove -= units;
            share.setQuantity(share.getQuantity() - units);
            rowOf(share, rows).ifPresent(stock ->
                releaseOnRow(order, share.getProductId(), stock, units, "başka depodan çıkacak"));
            openShare(order, share, row, units, "çıkacağı depoda ayrıldı");
        }
        return claimed;
    }

    /**
     * Çıkan malın payını kapatır: önce aynı satırdaki, sonra öbür depolardaki paylar. Yoldaki
     * bir sevkiyatın sahiplendiği pay en sona kalır; önce kapansaydı o sevkiyatın malı serbest
     * görünür ve satılabilirdi. Yalnızca rezerveyi düşürür; çıkan malı stoktan düşmek çağıranın
     * işidir.
     *
     * <p>Başka satırdaki paydan kapanan adet, malın çıktığı satıra yazılır. Payın eski satırında
     * kalsaydı iade edilen mal çıkmadığı depoya girerdi.</p>
     *
     * <p>Yoldaki sevkiyatı kapatan çağıran, bütün kalemlerin {@code orderQuantity} alanını önce
     * sıfırlar ve sonucu en son yazar; yoksa kendi sahiplendiği ya da az önce kapattığı pay
     * başkasınınmış gibi sona kalır.</p>
     *
     * @param preferredRow malın çıktığı satır; satır silinmişse {@code null}
     * @return kapatılan adet; açık pay yetmezse istenenden azdır
     */
    @Transactional
    public int consume(Order order, Long productId, Stock preferredRow, int quantity) {
        orders.findByIdForUpdate(order.getId());
        List<OrderStockAllocation> open = sameRowFirst(openShares(order.getId(), productId), preferredRow);
        Map<Long, Stock> rows = lockRows(open);
        Map<Long, Integer> freeByRow = freeByRow(order.getId(), productId);
        int left = quantity;
        for (OrderStockAllocation share : open) {
            int units = Math.min(Math.min(left, share.remaining()), freeByRow.get(share.getStockId()));
            if (units <= 0) continue;
            freeByRow.merge(share.getStockId(), -units, Integer::sum);
            closeUnits(order, share, rows, units, preferredRow);
            left -= units;
        }
        for (OrderStockAllocation share : open) {
            int units = Math.min(left, share.remaining());
            if (units <= 0) continue;
            closeUnits(order, share, rows, units, preferredRow);
            left -= units;
        }
        open.stream().filter(share -> share.getQuantity() == 0).forEach(allocations::delete);
        return quantity - left;
    }

    private void closeUnits(Order order, OrderStockAllocation share, Map<Long, Stock> rows, int units,
                            Stock leftFrom) {
        rowOf(share, rows).ifPresent(stock ->
            releaseOnRow(order, share.getProductId(), stock, units, "sevkiyatla çıktı"));
        OrderStockAllocation shipped = share;
        if (leftFrom != null && !leftFrom.getId().equals(share.getStockId())) {
            share.setQuantity(share.getQuantity() - units);
            shipped = newShare(share.getOrderItem(), new AllocationLine(share.getProductId(), leftFrom.getId(),
                leftFrom.getWarehouse().getId(), units));
        }
        shipped.setShippedQuantity(shipped.getShippedQuantity() + units);
        allocations.save(shipped);
    }

    /**
     * Geri gelen malı siparişe yeniden ayırır: çıkmış sayılan adet kapandığı paydan alınır ve
     * {@code row} üzerinde yeni bir pay olur. Siparişin toplam payı değişmez. Artık mal
     * beklemeyen siparişte mal serbest döner ({@link #settleReturned}).
     */
    @Transactional
    public void restore(Order order, Long productId, Stock row, int quantity) {
        orders.findByIdForUpdate(order.getId());
        if (orders.findStatusById(order.getId()).map(WAITS_FOR_NOTHING::contains).orElse(true)) {
            settleReturned(order, productId, row, quantity);
            return;
        }
        List<OrderStockAllocation> shipped = sameRowFirst(sharesOf(order.getId(), productId).stream()
            .filter(share -> share.getShippedQuantity() > 0).toList(), row);
        int left = quantity;
        for (OrderStockAllocation share : shipped) {
            int units = Math.min(left, share.getShippedQuantity());
            if (units <= 0) break;
            share.setShippedQuantity(share.getShippedQuantity() - units);
            share.setQuantity(share.getQuantity() - units);
            openShare(order, share, row, units, "geri geldi, yeniden ayrıldı");
            left -= units;
        }
        if (left > 0) {
            logger.warn("Sipariş {} ürün {}: geri gelen {} adedin çıkmış payı bulunamadı, mal serbest döndü",
                order.getOrderNumber(), productId, left);
        }
    }

    /**
     * Sevkiyatla çıkıp geri gelen ve siparişe yeniden ayrılmayan adedi çıkmış saymayı bırakır.
     * Çıkmış kalsaydı {@link #deliveredWithoutShipment} onu siparişin kendi teslimi sanır ve
     * sonraki sevkiyatın malı stoktan düşmezdi.
     *
     * @param row malın döndüğü satır; adet önce oradan çıkmış paydan düşer, böylece hâlâ dışarıda olan
     *            malın çıktığı satır doğru kalır
     */
    @Transactional
    public void settleReturned(Order order, Long productId, Stock row, int quantity) {
        orders.findByIdForUpdate(order.getId());
        int left = quantity;
        for (OrderStockAllocation share : sameRowFirst(sharesOf(order.getId(), productId), row)) {
            int units = Math.min(left, share.getShippedQuantity());
            share.setShippedQuantity(share.getShippedQuantity() - units);
            share.setReleasedQuantity(share.getReleasedQuantity() + units);
            left -= units;
        }
    }

    /**
     * Siparişin kendi tesliminde stoktan düşmüş, hiçbir sevkiyata yazılmamış adedi. Plan açıkken
     * panelden teslim edilen siparişin sevkiyatı kapanırken bu adet ikinci kez düşülmez.
     *
     * <p>Teslim anında yolda olan başka bir sevkiyatın payından düşen adet sayılmaz; o sevkiyat
     * kapanırken kullanılacaktır.</p>
     *
     * <p>Siparişin şimdiki durumuna bakılmaz: teslimden sonra iade edilen siparişin malı da
     * stoktan bir kez düşmüştür.</p>
     */
    @Transactional
    public int deliveredWithoutShipment(Long orderId, Long productId, Long excludingTransferId) {
        int shipped = sharesOf(orderId, productId).stream()
            .mapToInt(OrderStockAllocation::getShippedQuantity).sum();
        int onShipments = shipmentItems.findCompletedByOrderId(orderId).stream()
            .filter(item -> isFor(item, productId, excludingTransferId))
            .mapToInt(item -> Math.max(0, item.getOrderQuantity() - returnedOf(item))).sum();
        int ofOpenShipments = onTheRoad(orderId, productId, excludingTransferId).stream()
            .mapToInt(StockTransferItem::getDeductedByOrder).sum();
        return Math.max(0, shipped - onShipments - ofOpenShipments);
    }

    /**
     * {@link #deliveredWithoutShipment} adedinin, yoldaki hiçbir sevkiyata söz verilmemiş kısmı.
     * Söz verilen adet o sevkiyat kapanırken karşılanacaktır; başkası sayarsa iki kez kullanılır.
     */
    @Transactional
    public int deliveredWithoutAnyShipment(Long orderId, Long productId) {
        int promisedFromDelivered = Math.max(0, promisedUnits(onTheRoad(orderId, productId, null))
            - unitsOf(openShares(orderId, productId)));
        return Math.max(0, deliveredWithoutShipment(orderId, productId, null) - promisedFromDelivered);
    }

    /**
     * Pay kaydından önce kapanmış siparişin payını geçmişinden bir kez kurar.
     *
     * <p>Böyle bir siparişin sevkiyatı, iadesi ya da silinmesi hâlâ onun rezervesine dokunur.
     * Eski kural kullanılır: pay, kalemin tek satırıdır.</p>
     *
     * <p>Pay, çıkmış ya da bekleyen adet kalmasa da serbest bırakılmış olarak yazılır. Yazılmasaydı
     * sonraki çağrı, sevkiyat kalemlerine burada yazılan adetleri geçmiş sanıp baştan hesaplar ve
     * hiçbir yerde ayrılmamış malı siparişin açık payı yapardı.</p>
     */
    private void recordPastShipments(Long orderId) {
        List<OrderItem> untracked = allocations.findItemsWithoutAllocations(orderId);
        OrderStatus status = orders.findStatusById(orderId).orElse(null);
        if (untracked.isEmpty() || status == null || !PAST_DELIVERY.contains(status)) return;
        boolean cancelled = wasLeftCancelled(orderId);
        List<StockTransferItem> completed = shipmentItems.findCompletedByOrderId(orderId);
        boolean deductedByOrder = wasDeductedByOrder(orderId, status, completed);
        for (OrderItem item : untracked) {
            for (AllocationLine line : singleRowLine(item)) {
                savePastShare(item, line, cancelled ? new PastUse(0, 0)
                    : pastUse(line, completed, deductedByOrder, WAITS_FOR_NOTHING.contains(status)));
            }
        }
    }

    /**
     * Sipariş iptal edilmiş, sonra yalnızca parası mı iade edilmiş? İptal rezerveyi zaten
     * bırakmıştır. Geç ödemeyle iptalden dönen siparişin geçmişinde iptalden sonra başka durum olur.
     */
    private boolean wasLeftCancelled(Long orderId) {
        return statusHistory.findFirstByOrderIdAndNewStatusNotOrderByIdDesc(orderId, OrderStatus.REFUNDED.name())
            .filter(last -> OrderStatus.CANCELLED.name().equals(last.getNewStatus())).isPresent();
    }

    /**
     * Eski siparişin malı panelden ya da kargodan teslimde mi düştü? Teslim durumunu bir sevkiyat
     * verdiyse stoktan yalnızca o sevkiyatın adedi düşmüş, kalanı ayrılmış durmuştur.
     */
    private boolean wasDeductedByOrder(Long orderId, OrderStatus status, List<StockTransferItem> completed) {
        return statusHistory.findFirstByOrderIdAndNewStatusOrderByIdAsc(orderId, OrderStatus.DELIVERED.name())
            .map(delivery -> !SHIPMENT_SOURCE.equals(delivery.getChangeSource()))
            .orElse(completed.isEmpty() && !WAITS_FOR_NOTHING.contains(status));
    }

    /** Eski siparişin çıkmış ve hâlâ ayrılmış duran adedi; kalemin kalanı serbest bırakılmıştır. */
    private record PastUse(int shipped, int waiting) {}

    private PastUse pastUse(AllocationLine line, List<StockTransferItem> completed,
                            boolean deductedByOrder, boolean returnsCameBackFree) {
        int notShipped = line.quantity();
        int cameBack = 0;
        for (StockTransferItem item : completed) {
            if (!isFor(item, line.productId(), null)
                    || (item.getStockId() != null && !item.getStockId().equals(line.stockId()))) continue;
            int before = item.getOrderQuantity();
            int units = Math.min(item.getQuantity() - before, notShipped);
            int returned = Math.min(returnedOf(item), before + units) - Math.min(returnedOf(item), before);
            item.setOrderQuantity(before + units);
            notShipped += returned - units;
            cameBack += returned;
        }
        int reservedAgain = Math.min(cameBack, notShipped);
        int waiting = deductedByOrder ? reservedAgain : notShipped;
        int shipped = line.quantity() - waiting;
        // Kapanmış siparişe dönen mal yeniden ayrılmamış, serbest kalmıştır.
        return new PastUse(shipped, returnsCameBackFree ? waiting - reservedAgain : waiting);
    }

    private void savePastShare(OrderItem item, AllocationLine line, PastUse use) {
        OrderStockAllocation share = newShare(item, line);
        share.setShippedQuantity(use.shipped());
        share.setReleasedQuantity(line.quantity() - use.shipped() - use.waiting());
        share.setLegacy(true);
        allocations.save(share);
    }

    /** {@code source} payından alınan adedi {@code row} üzerinde ayırır; boşalan pay silinir. */
    private void openShare(Order order, OrderStockAllocation source, Stock row, int units, String reason) {
        save(source.getOrderItem(), List.of(new AllocationLine(source.getProductId(), row.getId(),
            row.getWarehouse().getId(), units)), false);
        int oldReserved = reservedOf(row);
        row.setReservedQuantity(oldReserved + units);
        stocks.save(row);
        logEvent(order, StockEventType.RESERVED, source.getProductId(), row.getId(),
            oldReserved, row.getReservedQuantity(), reason + " — " + units + " adet");
        if (source.getQuantity() == 0) allocations.delete(source);
    }

    private void releaseOnRow(Order order, Long productId, Stock stock, int units, String reason) {
        int oldReserved = reservedOf(stock);
        stock.setReservedQuantity(Math.max(0, oldReserved - units));
        stocks.save(stock);
        logEvent(order, StockEventType.RELEASED, productId, stock.getId(),
            oldReserved, stock.getReservedQuantity(), reason + " — " + units + " adet");
    }

    /** Satır başına, yoldaki hiçbir sevkiyatın sahiplenmediği açık pay. */
    private Map<Long, Integer> freeByRow(Long orderId, Long productId) {
        Map<Long, Integer> free = new HashMap<>();
        openShares(orderId, productId).forEach(share -> free.merge(share.getStockId(), share.remaining(), Integer::sum));
        onTheRoad(orderId, productId, null).stream().filter(item -> item.getStockId() != null)
            .forEach(item -> free.merge(item.getStockId(), -item.closedShare(), Integer::sum));
        return free;
    }

    private List<StockTransferItem> onTheRoad(Long orderId, Long productId, Long excludingTransferId) {
        return shipmentItems.findOnTheRoadByOrderId(orderId).stream()
            .filter(item -> isFor(item, productId, excludingTransferId)).toList();
    }

    private static boolean isFor(StockTransferItem item, Long productId, Long excludingTransferId) {
        return item.getProduct().getId().equals(productId)
            && !item.getTransfer().getId().equals(excludingTransferId);
    }

    /** Yoldaki kalemlerin, siparişin hâlâ açık duran payından beklediği adet. */
    private static int promisedUnits(List<StockTransferItem> items) {
        return items.stream().mapToInt(StockTransferItem::closedShare).sum();
    }

    private static int returnedOf(StockTransferItem item) {
        return item.getReturnedQuantity() == null ? 0 : item.getReturnedQuantity();
    }

    private List<OrderStockAllocation> openShares(Long orderId, Long productId) {
        return openShares(orderId).stream().filter(share -> share.getProductId().equals(productId)).toList();
    }

    private List<OrderStockAllocation> sharesOf(Long orderId, Long productId) {
        return allocations.findByOrderId(orderId).stream()
            .filter(share -> share.getProductId().equals(productId)).toList();
    }

    private static int unitsOf(List<OrderStockAllocation> shares) {
        return shares.stream().mapToInt(OrderStockAllocation::remaining).sum();
    }

    private static List<OrderStockAllocation> sameRowFirst(List<OrderStockAllocation> shares, Stock row) {
        if (row == null) return shares;
        return shares.stream()
            .sorted(Comparator.comparing(share -> !share.getStockId().equals(row.getId()))).toList();
    }

    /**
     * Kalan payları satışa çevirir: her payın stoğu ve rezervesi kendi satırından düşer. Mal gittiği
     * için stok yetmese de düşer; sıfırda dursaydı satırda zaten olan eksik silinirdi.
     *
     * <p>Sipariş durumu değişmeden önce çağrılır ({@link #openAllocations}).</p>
     */
    @Transactional
    public void deliverRemaining(Order order) {
        orders.findByIdForUpdate(order.getId());
        List<OrderStockAllocation> open = openAllocations(order);
        Map<Long, Stock> rows = lockRows(open);
        noteDeliveredOnOpenShipments(order, open);
        for (OrderStockAllocation share : open) {
            int units = share.remaining();
            share.setShippedQuantity(share.getShippedQuantity() + units);
            rowOf(share, rows).ifPresent(stock -> {
                int oldQuantity = stock.getQuantity();
                stock.setQuantity(quantityAfterDelivery(share, stock, units));
                stock.setReservedQuantity(Math.max(0, reservedOf(stock) - units));
                logEvent(order, StockEventType.QUANTITY_CHANGED, share.getProductId(), stock.getId(),
                    oldQuantity, stock.getQuantity(), "teslim edildi (" + units + " adet)");
                receiptShortages.closeOldOnesIfNewlyShort(stock, oldQuantity);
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
     * Payın gerçek dağılımı bilinmeyen eski siparişte ve emanet depoda stok sıfırda durur, ama
     * satırda zaten olan eksik silinmez.
     */
    private static int quantityAfterDelivery(OrderStockAllocation share, Stock stock, int units) {
        int exact = stock.getQuantity() - units;
        boolean stopsAtZero = share.isLegacy()
            || stock.getWarehouse().getWarehouseType() == WarehouseType.EMANET_DEPO;
        return stopsAtZero ? Math.min(stock.getQuantity(), Math.max(0, exact)) : exact;
    }

    /**
     * Teslimde düşen adedi, onu sahiplenmiş yoldaki sevkiyatlara yazar. Yazılmasaydı sevkiyat
     * kapanırken bu adet, teslimden sonra geri gelip yeniden ayrılan maldan ayırt edilemez ve o
     * mal ikinci kez stoktan düşerdi.
     */
    private void noteDeliveredOnOpenShipments(Order order, List<OrderStockAllocation> delivered) {
        Map<Long, Integer> unitsByProduct = new HashMap<>();
        delivered.forEach(share -> unitsByProduct.merge(share.getProductId(), share.remaining(), Integer::sum));
        for (StockTransferItem item : shipmentItems.findOnTheRoadByOrderId(order.getId())) {
            Long productId = item.getProduct().getId();
            int units = Math.min(item.closedShare(), unitsByProduct.getOrDefault(productId, 0));
            if (units <= 0) continue;
            item.setDeductedByOrder(item.getDeductedByOrder() + units);
            unitsByProduct.merge(productId, -units, Integer::sum);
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
        open.forEach(share -> freeUnits(order, share, rows, share.remaining(), reason));
        stocks.saveAll(rows.values());
        allocations.saveAll(open);
        for (OrderItem item : untrackedItems(order)) {
            logEvent(order, StockEventType.RELEASED, item.getProduct().getId(), null, item.getQuantity(), 0,
                reason + " — " + item.getQuantity() + " adet serbest (stok kaydı yok)");
        }
    }

    /**
     * Sevkiyatla geri gelip siparişe yeniden ayrılmış malı siparişten çözer; mal raftadır.
     *
     * <p>En yeni paydan başlar: geri gelen mal yeni bir pay açar ({@link #restore}). Yoldaki
     * sevkiyata söz verilmiş adede dokunmaz; o mal yeniden çıkıyordur.</p>
     *
     * @param cameBack ürün başına geri gelen adet
     */
    @Transactional
    public void releaseReturned(Order order, Map<Long, Integer> cameBack, String reason) {
        orders.findByIdForUpdate(order.getId());
        List<OrderStockAllocation> newestFirst = openAllocations(order).stream()
            .sorted(Comparator.comparing(OrderStockAllocation::getId).reversed()).toList();
        Map<Long, Stock> rows = lockRows(newestFirst);
        Map<Long, Integer> left = new HashMap<>(cameBack);
        for (OrderStockAllocation share : newestFirst) {
            Long productId = share.getProductId();
            int free = freeByRow(order.getId(), productId).getOrDefault(share.getStockId(), 0);
            int units = Math.min(Math.min(left.getOrDefault(productId, 0), share.remaining()), free);
            if (units <= 0) continue;
            left.merge(productId, -units, Integer::sum);
            freeUnits(order, share, rows, units, reason);
        }
        stocks.saveAll(rows.values());
        allocations.saveAll(newestFirst);
    }

    /**
     * İade yüzünden kapanan siparişin yoldaki sevkiyatlara söz verdiği malı o sevkiyatların kendi
     * ayırdığı mal yapar; stok ve satırdaki toplam rezerve değişmez. Sevkiyat kapanırsa mal stoktan
     * düşer, iptal edilirse serbest kalır. Sipariş onu şimdi çıkmış saysaydı, iptal edilen sevkiyatın
     * malı stoğa bir daha dönmezdi.
     *
     * <p>Müşterinin geri vereceği adet siparişten başka yolla çıkmış maldan fazlaysa, fazlası sevkiyatı
     * daha kapatılmamış maldır. O kadarı siparişte kalır ve {@link #deliverRemaining} ile düşer.</p>
     *
     * @param fromCustomer ürün başına, müşteriden geri gelecek adet
     */
    @Transactional
    public void leaveToShipments(Order order, Map<Long, Integer> fromCustomer) {
        orders.findByIdForUpdate(order.getId());
        List<OrderStockAllocation> open = openAllocations(order);
        Map<Long, Integer> staysWithOrder = new HashMap<>();
        for (StockTransferItem item : shipmentItems.findOnTheRoadByOrderId(order.getId())) {
            Long productId = item.getProduct().getId();
            int stays = Math.min(item.closedShare(), staysWithOrder.computeIfAbsent(productId, id ->
                Math.max(0, fromCustomer.getOrDefault(id, 0) - unitsSentOtherwise(order.getId(), id))));
            staysWithOrder.merge(productId, -stays, Integer::sum);
            int toMove = item.closedShare() - stays;
            for (OrderStockAllocation share : open) {
                if (!share.getProductId().equals(productId) || !share.getStockId().equals(item.getStockId())) continue;
                int units = Math.min(toMove, share.remaining());
                share.setReleasedQuantity(share.getReleasedQuantity() + units);
                item.setOrderQuantity(item.getOrderQuantity() - units);
                item.setReleasedByOrder(item.getReleasedByOrder() + units);
                toMove -= units;
            }
        }
        allocations.saveAll(open);
    }

    /** Siparişten çıkmış ya da yoldaki hiçbir sevkiyata söz verilmediği için çıkmış sayılacak adet. */
    private int unitsSentOtherwise(Long orderId, Long productId) {
        return sharesOf(orderId, productId).stream().mapToInt(OrderStockAllocation::getShippedQuantity).sum()
            + claimable(orderId, productId, null);
    }

    private void freeUnits(Order order, OrderStockAllocation share, Map<Long, Stock> rows, int units, String reason) {
        share.setReleasedQuantity(share.getReleasedQuantity() + units);
        rowOf(share, rows).ifPresent(stock -> {
            int oldReserved = reservedOf(stock);
            stock.setReservedQuantity(Math.max(0, oldReserved - units));
            logEvent(order, StockEventType.RELEASED, share.getProductId(), stock.getId(),
                oldReserved, stock.getReservedQuantity(), reason + " — " + units + " adet serbest");
        });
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
    static Map<Long, Integer> orderedUnits(OrderItem item) {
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
            OrderStockAllocation share = newShare(item, line);
            share.setLegacy(legacy);
            shares.add(share);
        }
        allocations.saveAll(shares);
    }

    private static OrderStockAllocation newShare(OrderItem item, AllocationLine line) {
        OrderStockAllocation share = new OrderStockAllocation();
        share.setOrderItem(item);
        share.setProductId(line.productId());
        share.setStockId(line.stockId());
        share.setWarehouseId(line.warehouseId());
        share.setQuantity(line.quantity());
        return share;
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
