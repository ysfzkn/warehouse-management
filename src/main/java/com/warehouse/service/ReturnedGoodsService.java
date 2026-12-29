package com.warehouse.service;

import com.warehouse.entity.Customer;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.ReturnRequest;
import com.warehouse.entity.ReturnRequestItem;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockEvent;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.entity.TransferReturnItem;
import com.warehouse.enums.ReturnStatus;
import com.warehouse.enums.StockEventSource;
import com.warehouse.enums.StockEventType;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.ReturnRequestRepository;
import com.warehouse.repository.StockEventRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.StockTransferItemRepository;
import com.warehouse.repository.TransferReturnRepository;
import com.warehouse.repository.WarehouseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/**
 * Siteden açılan iade talebinin malını stoğa geri koyar.
 *
 * <p>Teslim, siparişin her payını kendi satırından düşer; iade de aynı paylardan geri verir. Kalemin
 * tek satırına bakılsaydı iade edilen set hiç dönmez, birden çok depodan çıkan malın hepsi tek depoya
 * girerdi.</p>
 */
@Service
public class ReturnedGoodsService {

    private static final Logger logger = LoggerFactory.getLogger(ReturnedGoodsService.class);

    /** Malı henüz teslim alınmamış, reddedilmemiş talepler. */
    private static final List<ReturnStatus> AWAITS_GOODS = List.of(
        ReturnStatus.PENDING, ReturnStatus.APPROVED, ReturnStatus.CARGO_WAITING);
    private static final String RETURN_REASON = "iade";

    private final OrderAllocationService orderAllocations;
    private final OrderStockAllocationRepository allocations;
    private final StockTransferItemRepository shipmentItems;
    private final TransferReturnRepository shipmentReturns;
    private final ReturnRequestRepository requests;
    private final StockRepository stocks;
    private final StockEventRepository stockEvents;
    private final ProductRepository products;
    private final WarehouseRepository warehouses;
    private final ReturnStockRows returnRows;

    public ReturnedGoodsService(OrderAllocationService orderAllocations, OrderStockAllocationRepository allocations,
                                StockTransferItemRepository shipmentItems, TransferReturnRepository shipmentReturns,
                                ReturnRequestRepository requests, StockRepository stocks,
                                StockEventRepository stockEvents, ProductRepository products,
                                WarehouseRepository warehouses, ReturnStockRows returnRows) {
        this.orderAllocations = orderAllocations;
        this.allocations = allocations;
        this.shipmentItems = shipmentItems;
        this.shipmentReturns = shipmentReturns;
        this.requests = requests;
        this.stocks = stocks;
        this.stockEvents = stockEvents;
        this.products = products;
        this.warehouses = warehouses;
        this.returnRows = returnRows;
    }

    /**
     * Talebin malını çıktığı satırlara ekler. Sevkiyat iadesiyle zaten geri gelmiş adet yeniden
     * eklenmez.
     *
     * <p>Siparişi çağıran kilitler, stok satırları burada numara sırasıyla tek seferde kilitlenir.</p>
     */
    @Transactional
    public void receive(ReturnRequest request) {
        Order order = request.getOrder();
        Map<Long, Stock> rows = lockRows(order, request);
        settleOpenShares(order);

        List<OrderStockAllocation> shares = allocations.findByOrderId(order.getId());
        Map<Long, Integer> stillOut = shares.stream().collect(Collectors.toMap(
            OrderStockAllocation::getId, OrderStockAllocation::getShippedQuantity));
        Map<Long, Integer> alreadyBack = broughtBackSinceRequest(request, shares);
        for (ReturnRequestItem item : request.getItems()) {
            OrderItem line = item.getOrderItem();
            if (shares.stream().noneMatch(share -> isOf(share, line))) {
                putBackToLineRow(request, item, rows);
                continue;
            }
            OrderAllocationService.orderedUnits(line).forEach((productId, ordered) -> {
                int units = (int) ((long) ordered * item.getQuantity() / line.getQuantity());
                units -= takeUpTo(units, alreadyBack, productId);
                putBackToShares(request, line, productId, units, shares, stillOut, rows);
            });
        }
    }

    /**
     * Panelden iade edildi ya da parası iade edildi yapılan siparişin açık paylarını kapatır; mal rafta
     * sayılır. Malı beklenen bir iade talebi varsa yalnızca raftaki serbest kalır, müşterideki çıkmış
     * sayılır: hepsi bırakılsaydı müşteride kalan mal satışa açılır, "Teslim Alındı" da bunu düzeltemezdi.
     *
     * <p>Sipariş durumu değişmeden önce çağrılır; siparişi çağıran kilitler.</p>
     */
    @Transactional
    public void closeOrder(Order order) {
        if (requests.findByOrderIdAndStatusIn(order.getId(), AWAITS_GOODS).isEmpty()) {
            orderAllocations.releaseRemaining(order, RETURN_REASON);
        } else {
            settleOpenShares(order);
        }
    }

    /**
     * Sevkiyatla geri gelip yeniden ayrılmış mal raftadır, serbest kalır; kalan açık paylar sevkiyat
     * kaydı olmadan kargoyla çıkmıştır, stoktan düşer.
     */
    private void settleOpenShares(Order order) {
        // Kargo takip numarası varsa geri gelen mal kargoyla yeniden gönderilmiş olabilir; çıkış anı
        // saklanmadığından satışa açılmaz.
        if (order.getCargoTrackingNo() == null || order.getCargoTrackingNo().isBlank()) {
            orderAllocations.releaseReturned(order, broughtBack(order, item -> 0), RETURN_REASON);
        }
        orderAllocations.deliverRemaining(order);
    }

    /** Pay kaydından önce teslim edilmiş sipariş: malın çıktığı tek bilinen satır kalemindir. */
    private void putBackToLineRow(ReturnRequest request, ReturnRequestItem item, Map<Long, Stock> rows) {
        // Eski set kalemi satır taşımaz; teslimi de stoktan düşmemiştir.
        Long stockId = item.getOrderItem().getStockId();
        Stock row = stockId == null ? null : rows.get(stockId);
        if (row == null) {
            logger.warn("İade {} ürün {}: malın çıktığı stok satırı bilinmiyor, stoğa eklenmedi",
                request.getReturnNumber(), item.getProduct().getId());
            return;
        }
        putBack(request, item.getProduct().getId(), row, item.getQuantity());
    }

    private Map<Long, Stock> lockRows(Order order, ReturnRequest request) {
        // Eski siparişin payı ilk okumada yazılır; satırları ancak ondan sonra bellidir.
        orderAllocations.openAllocations(order);
        TreeSet<Long> stockIds = allocations.findByOrderId(order.getId()).stream()
            .map(OrderStockAllocation::getStockId).collect(Collectors.toCollection(TreeSet::new));
        request.getItems().stream().map(item -> item.getOrderItem().getStockId())
            .filter(Objects::nonNull).forEach(stockIds::add);
        if (stockIds.isEmpty()) return Map.of();
        return stocks.findAllByIdForUpdate(stockIds).stream()
            .collect(Collectors.toMap(Stock::getId, Function.identity()));
    }

    /**
     * Ürün başına, siparişin payından çıkıp sevkiyat iadesiyle geri gelen adet. Kalemin
     * {@code notCounted} kadarı sayılmaz; siparişin payı her zaman önce geri gelir.
     */
    private Map<Long, Integer> broughtBack(Order order, ToIntFunction<StockTransferItem> notCounted) {
        Map<Long, Integer> returned = new HashMap<>();
        for (StockTransferItem item : shipmentItems.findCompletedByOrderId(order.getId())) {
            int ofOrder = Math.min(item.getReturnedQuantity(), item.getOrderQuantity())
                - Math.min(notCounted.applyAsInt(item), item.getOrderQuantity());
            returned.merge(item.getProduct().getId(), ofOrder, Integer::sum);
        }
        return returned;
    }

    /**
     * Ürün başına, talep açıldıktan sonra sevkiyat iadesiyle geri gelmiş ve yeniden çıkmamış adet.
     * Talepten önce dönen mal talebin malı değildir: müşteri elinde olmayanı iade edemez.
     *
     * <p>Dönen adet tek başına yetmez: siparişi açık bırakan iadeden sonra mal yeniden çıkmış
     * olabilir. Dışarıda olmayan adet de yetmez: hiç çıkmadan serbest bırakılanı da kapsar.</p>
     */
    private Map<Long, Integer> broughtBackSinceRequest(ReturnRequest request, List<OrderStockAllocation> shares) {
        Order order = request.getOrder();
        Map<Long, Integer> sinceRequest = shipmentReturns
            .findItemsRecordedAfter(order.getId(), request.getCreatedAt()).stream()
            .collect(Collectors.toMap(item -> item.getTransferItem().getId(), TransferReturnItem::getQuantity,
                Integer::sum));
        Map<Long, Integer> returned = broughtBack(order,
            item -> item.getReturnedQuantity() - sinceRequest.getOrDefault(item.getId(), 0));
        Map<Long, Integer> notOut = new HashMap<>();
        shares.stream().map(OrderStockAllocation::getOrderItem)
            .collect(Collectors.toMap(OrderItem::getId, OrderAllocationService::orderedUnits, (first, same) -> first))
            .values().forEach(units -> units.forEach((productId, ordered) ->
                notOut.merge(productId, ordered, Integer::sum)));
        shares.forEach(share -> notOut.merge(share.getProductId(), -share.getShippedQuantity(), Integer::sum));
        returned.replaceAll((productId, units) ->
            Math.max(0, Math.min(units, notOut.getOrDefault(productId, 0))));
        return returned;
    }

    /**
     * Adedi payların satırlarına, hiçbirine verdiğinden fazlasını koymadan dağıtır: önce iade edilen
     * kalemin, sonra aynı ürünün öbür kalemlerinin payları, kayıt sırasıyla.
     */
    private void putBackToShares(ReturnRequest request, OrderItem line, Long productId, int units,
                                 List<OrderStockAllocation> shares, Map<Long, Integer> stillOut,
                                 Map<Long, Stock> rows) {
        List<OrderStockAllocation> ofProduct = shares.stream()
            .filter(share -> share.getProductId().equals(productId))
            .sorted(Comparator.comparing(share -> !isOf(share, line))).toList();
        int left = units;
        for (OrderStockAllocation share : ofProduct) {
            int here = takeUpTo(left, stillOut, share.getId());
            if (here <= 0) continue;
            left -= here;
            rowFor(share, request.getOrder(), rows).ifPresent(row -> putBack(request, productId, row, here));
        }
        if (left > 0) {
            logger.warn("İade {} ürün {}: {} adedin çıktığı kayıt bulunamadı, stoğa eklenmedi",
                request.getReturnNumber(), productId, left);
        }
    }

    private Optional<Stock> rowFor(OrderStockAllocation share, Order order, Map<Long, Stock> rows) {
        Stock row = rows.get(share.getStockId());
        if (row != null) return Optional.of(row);
        Customer customer = order.getCustomer();
        Optional<Stock> replacement = products.findById(share.getProductId()).flatMap(product ->
            warehouses.findById(share.getWarehouseId()).map(warehouse -> returnRows.findOrOpen(product, warehouse,
                customer.getFirstName() + " " + customer.getLastName(), customer.getPhone())));
        if (replacement.isEmpty()) {
            logger.warn("Sipariş {}: iade edilen ürün {} için depo {} artık yok, mal stoğa eklenmedi",
                order.getOrderNumber(), share.getProductId(), share.getWarehouseId());
        }
        return replacement;
    }

    private void putBack(ReturnRequest request, Long productId, Stock row, int units) {
        int before = row.getQuantity();
        row.setQuantity(before + units);
        stocks.save(row);

        StockEvent event = new StockEvent();
        event.setStockId(row.getId());
        event.setProductId(productId);
        event.setEventType(StockEventType.QUANTITY_CHANGED);
        event.setOldValue(before);
        event.setNewValue(row.getQuantity());
        event.setSource(StockEventSource.ORDER);
        event.setSourceDetail("İade " + request.getReturnNumber() + " teslim alındı (+" + units + " adet)");
        event.setOrderNumber(request.getOrder().getOrderNumber());
        stockEvents.save(event);
    }

    private static boolean isOf(OrderStockAllocation share, OrderItem line) {
        return share.getOrderItem().getId().equals(line.getId());
    }

    /** Havuzdan en çok {@code wanted} adet alır; alınanı havuzdan düşer. */
    private static int takeUpTo(int wanted, Map<Long, Integer> pool, Long key) {
        int taken = Math.min(wanted, pool.getOrDefault(key, 0));
        pool.merge(key, -taken, Integer::sum);
        return taken;
    }
}
