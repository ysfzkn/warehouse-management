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
import com.warehouse.enums.StockEventSource;
import com.warehouse.enums.StockEventType;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.StockEventRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.StockTransferItemRepository;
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

    private final OrderAllocationService orderAllocations;
    private final OrderStockAllocationRepository allocations;
    private final StockTransferItemRepository shipmentItems;
    private final StockRepository stocks;
    private final StockEventRepository stockEvents;
    private final ProductRepository products;
    private final WarehouseRepository warehouses;
    private final ReturnStockRows returnRows;

    public ReturnedGoodsService(OrderAllocationService orderAllocations, OrderStockAllocationRepository allocations,
                                StockTransferItemRepository shipmentItems, StockRepository stocks,
                                StockEventRepository stockEvents, ProductRepository products,
                                WarehouseRepository warehouses, ReturnStockRows returnRows) {
        this.orderAllocations = orderAllocations;
        this.allocations = allocations;
        this.shipmentItems = shipmentItems;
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
     * <p>Hiç teslim edilmeden dönen ya da sevkiyattan dönüp siparişe yeniden ayrılmış mal hâlâ
     * rezervededir: önce çıkmış sayılır, sonra geri girer; böylece rezervesi kapanır.</p>
     *
     * <p>Siparişi çağıran kilitler, stok satırları burada numara sırasıyla tek seferde kilitlenir.</p>
     */
    @Transactional
    public void receive(ReturnRequest request) {
        Order order = request.getOrder();
        Map<Long, Stock> rows = lockRows(order, request);
        orderAllocations.deliverRemaining(order);

        List<OrderStockAllocation> shares = allocations.findByOrderId(order.getId());
        Map<Long, Integer> stillOut = shares.stream().collect(Collectors.toMap(
            OrderStockAllocation::getId, OrderStockAllocation::getShippedQuantity));
        Map<Long, Integer> alreadyBack = broughtBackByShipments(order, shares);
        for (ReturnRequestItem item : request.getItems()) {
            OrderItem line = item.getOrderItem();
            if (shares.stream().noneMatch(share -> isOf(share, line))) {
                // Pay kaydından önce teslim edilmiş sipariş: malın çıktığı tek bilinen satır kalemindir.
                Stock row = rows.get(line.getStockId());
                if (row != null) putBack(request, item.getProduct().getId(), row, item.getQuantity());
                continue;
            }
            OrderAllocationService.orderedUnits(line).forEach((productId, ordered) -> {
                int units = (int) ((long) ordered * item.getQuantity() / line.getQuantity());
                units -= takeUpTo(units, alreadyBack, productId);
                putBackToShares(request, line, productId, units, shares, stillOut, rows);
            });
        }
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
     * Ürün başına, siparişin sevkiyat iadesiyle geri gelmiş ve yeniden çıkmamış adedi.
     *
     * <p>Dönen adet tek başına yetmez: siparişi açık bırakan iadeden sonra mal yeniden çıkmış
     * olabilir. Dışarıda olmayan adet de yetmez: hiç çıkmadan serbest bırakılanı da kapsar.</p>
     */
    private Map<Long, Integer> broughtBackByShipments(Order order, List<OrderStockAllocation> shares) {
        Map<Long, Integer> returned = new HashMap<>();
        for (StockTransferItem item : shipmentItems.findCompletedByOrderId(order.getId())) {
            returned.merge(item.getProduct().getId(),
                Math.min(item.getReturnedQuantity(), item.getOrderQuantity()), Integer::sum);
        }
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
