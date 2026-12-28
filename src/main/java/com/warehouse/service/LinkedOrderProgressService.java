package com.warehouse.service;

import com.warehouse.entity.DeliveryReceipt;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.DeliveryReceiptStatus;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferStatus;
import com.warehouse.repository.DeliveryReceiptRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStatusHistoryRepository;
import com.warehouse.repository.StockTransferRepository;
import com.warehouse.util.CurrentUser;
import com.warehouse.util.OrderStatusHistoryFactory;
import com.warehouse.util.OrderStatusMachine;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Bağlı sevkiyattan sonra siparişin durumu.
 *
 * <p>Sevkiyat siparişin yalnızca bir kısmını götürdüyse sipariş yerinde kalır. Eskiden tek adet
 * çıksa da bütün sipariş "Teslim Edildi" oluyor, kalanı bir daha hiçbir yerde istenmiyordu.</p>
 *
 * <p>Kargo gönderisi açmaz ve müşteriye bildirim göndermez; mal kendi aracımızla ya da servisle
 * gidiyor. Geçmiş notlarını ise müşteri sipariş takip sayfasında görür.</p>
 */
@Service
public class LinkedOrderProgressService {

    private static final Logger logger = LoggerFactory.getLogger(LinkedOrderProgressService.class);

    /** Sevkiyatın ilerletebildiği durumlar. Kapanmış ya da iadesi istenmiş siparişe dokunulmaz. */
    private static final Set<OrderStatus> OPEN = EnumSet.of(
        OrderStatus.PENDING_PAYMENT, OrderStatus.PAID, OrderStatus.PREPARING, OrderStatus.SHIPPED);

    /** Malın sevkiyatla vardığı yer. */
    public enum ShipmentStage {
        ON_THE_ROAD(OrderStatus.SHIPPED, "Kendi aracımızla sevkiyat yola çıktı"),
        /** Mal servisin elinde; müşteriye ulaştığı makbuzdaki teslim onayıyla anlaşılır. */
        HANDED_TO_SERVICE(OrderStatus.SHIPPED, "Teslim edilmek üzere servise verildi"),
        DELIVERED_TO_CUSTOMER(OrderStatus.DELIVERED, "Kendi aracımızla teslim edildi");

        private final OrderStatus orderStatus;
        private final String description;

        ShipmentStage(OrderStatus orderStatus, String description) {
            this.orderStatus = orderStatus;
            this.description = description;
        }

        private String noteFor(StockTransfer transfer) {
            return description + " — transfer #" + transfer.getId();
        }
    }

    private final OrderRepository orders;
    private final OrderStatusHistoryRepository statusHistory;
    private final StockTransferRepository transfers;
    private final DeliveryReceiptRepository receipts;
    private final OrderAllocationService orderAllocations;
    private final OrderDeliveryService orderDelivery;
    private final EntityManager entityManager;

    public LinkedOrderProgressService(OrderRepository orders, OrderStatusHistoryRepository statusHistory,
                                      StockTransferRepository transfers, DeliveryReceiptRepository receipts,
                                      OrderAllocationService orderAllocations, OrderDeliveryService orderDelivery,
                                      EntityManager entityManager) {
        this.orders = orders;
        this.statusHistory = statusHistory;
        this.transfers = transfers;
        this.receipts = receipts;
        this.orderAllocations = orderAllocations;
        this.orderDelivery = orderDelivery;
        this.entityManager = entityManager;
    }

    /**
     * Sevkiyat ilerledikten sonra çağrılır; kalemlerin {@code orderQuantity} alanı ve siparişin
     * payları güncel olmalıdır.
     */
    @Transactional
    public void afterShipment(StockTransfer transfer, ShipmentStage stage) {
        Order order = lockOrderOf(transfer);
        if (order == null) return;
        if (leavesPartBehind(order, transfer, stage)) {
            addHistory(order, order.getStatus(), order.getStatus(),
                stage.noteFor(transfer) + ". Bu, siparişin bir kısmı; kalanı ayrıca gönderilecek.");
            return;
        }
        if (stage == ShipmentStage.DELIVERED_TO_CUSTOMER && !allArrived(otherShipments(order, transfer))) {
            // Öbür makbuzun malı hâlâ serviste ya da yolda. Sipariş şimdi teslim edilseydi kapıda
            // ödemenin tamamı, ulaşmamış mal için de tahsil edilmiş görünürdü.
            advanceOrNote(order, OrderStatus.SHIPPED, stage.noteFor(transfer)
                + ". Siparişin diğer sevkiyatının teslim onayı bekleniyor.");
            return;
        }
        advance(order, stage.orderStatus, stage.noteFor(transfer));
    }

    /**
     * Makbuzdaki teslim onayından sonra: siparişin bütün malı müşteriye ulaştıysa sipariş teslim
     * edilmiş olur. Çağıran makbuzu değiştirmeden önce {@link #lockOrderOf} çağırır.
     */
    @Transactional
    public void afterDeliveryConfirmed(StockTransfer transfer) {
        Order order = lockOrderOf(transfer);
        if (order == null || !OPEN.contains(order.getStatus())) return;
        List<StockTransfer> shipments = liveShipments(order);
        if (shipments.isEmpty() || hasOpenShare(order) || !allArrived(shipments)) {
            logger.info("Sipariş {}: transfer #{} teslim onaylandı ama siparişin tamamı henüz ulaşmadı",
                order.getOrderNumber(), transfer.getId());
            return;
        }
        advance(order, OrderStatus.DELIVERED, "Teslim alındığı onaylandı — transfer #" + transfer.getId());
    }

    /**
     * Makbuz düzeltildikten ya da bir sevkiyat iptal edildikten, silindikten sonra: siparişin
     * tamamı çıktıysa Kargoda, hepsi ulaştıysa Teslim Edildi olur. Sipariş yalnızca ileri gider.
     *
     * <p>Bakılmasaydı siparişi ilerletecek adım kalmazdı: açık payı olmayan sipariş yeni makbuza
     * da önerilmez.</p>
     *
     * @param transfer düzeltilen ya da kaldırılan sevkiyat; kalemleri ve paylar güncel olmalıdır
     */
    @Transactional
    public void afterCorrection(StockTransfer transfer, String reason) {
        Order order = lockOrderOf(transfer);
        if (order == null || !OPEN.contains(order.getStatus())) return;
        List<StockTransfer> shipments = liveShipments(order);
        if (shipments.stream().noneMatch(LinkedOrderProgressService::hasLeft) || hasOpenShare(order)) return;
        OrderStatus target = allArrived(shipments) ? OrderStatus.DELIVERED : OrderStatus.SHIPPED;
        if (order.getStatus() != target) advance(order, target, reason + " — transfer #" + transfer.getId());
    }

    /**
     * Malı tümüyle geri gelen siparişi iade edilmiş yapar. Para iadesi bilerek otomatik değildir.
     */
    @Transactional
    public void afterFullReturn(StockTransfer transfer, String note) {
        Order order = lockOrderOf(transfer);
        if (order != null) walkTo(order, OrderStatus.RETURNED, note);
    }

    /**
     * Bağlı siparişi kilitler ve güncel hâlini okur; bağ yoksa ya da sipariş silinmişse {@code null}.
     *
     * <p>Aynı siparişin iki makbuzu aynı anda onaylanabilir; ikincisi birincinin sonucunu ancak bu
     * kilitle görür. Makbuz satırından önce alınır: makbuz düzeltmesi de bu sırayla kilitler.</p>
     */
    @Transactional
    public Order lockOrderOf(StockTransfer transfer) {
        if (transfer == null || transfer.getOrderId() == null) return null;
        Order order = orders.findByIdForUpdate(transfer.getOrderId()).orElse(null);
        if (order != null) entityManager.refresh(order);
        return order;
    }

    /** Yola çıkan malın payı kapanana kadar açık görünür; bu sevkiyatın taşıdığı kalandan sayılmaz. */
    private boolean leavesPartBehind(Order order, StockTransfer transfer, ShipmentStage stage) {
        int open = orderAllocations.openAllocations(order).stream()
            .mapToInt(OrderStockAllocation::remaining).sum();
        int carried = stage != ShipmentStage.ON_THE_ROAD || transfer.getItems() == null ? 0
            : transfer.getItems().stream().mapToInt(StockTransferItem::getOrderQuantity).sum();
        return open > carried;
    }

    private boolean hasOpenShare(Order order) {
        return !orderAllocations.openAllocations(order).isEmpty();
    }

    /** Yolda ya da çıkmış, malı tümüyle geri dönmemiş sevkiyatlar. */
    private List<StockTransfer> liveShipments(Order order) {
        return transfers.findByOrderId(order.getId()).stream()
            .filter(LinkedOrderProgressService::stillCarriesGoods).toList();
    }

    private List<StockTransfer> otherShipments(Order order, StockTransfer transfer) {
        return liveShipments(order).stream()
            .filter(shipment -> !shipment.getId().equals(transfer.getId())).toList();
    }

    private boolean allArrived(List<StockTransfer> shipments) {
        if (shipments.isEmpty()) return true;
        Map<Long, DeliveryReceipt> receiptByTransfer = receipts
            .findByTransferIdIn(shipments.stream().map(StockTransfer::getId).toList()).stream()
            .collect(Collectors.toMap(receipt -> receipt.getTransfer().getId(), Function.identity()));
        return shipments.stream().allMatch(shipment ->
            hasLeft(shipment) && isConfirmed(receiptByTransfer.get(shipment.getId())));
    }

    private static boolean hasLeft(StockTransfer shipment) {
        return shipment.getStatus() == TransferStatus.COMPLETED;
    }

    /**
     * Yola çıkmamış sevkiyat beklenmez: reddedilen istek de {@code PENDING} kalır ve sipariş hiç
     * kapanamazdı. Malı tamamen geri dönen sevkiyatın makbuzu da hiç onaylanmaz.
     */
    private static boolean stillCarriesGoods(StockTransfer shipment) {
        int returned = shipment.getReturnedQuantity() == null ? 0 : shipment.getReturnedQuantity();
        return (hasLeft(shipment) || shipment.getStatus() == TransferStatus.IN_TRANSIT)
            && (returned == 0 || returned < shipment.getQuantity());
    }

    /** Makbuzu kesilmemiş sıradan transferin tamamlanması zaten müşteriye teslimdir. */
    private static boolean isConfirmed(DeliveryReceipt receipt) {
        return receipt == null || receipt.getStatus() == DeliveryReceiptStatus.DELIVERED;
    }

    /** Sipariş zaten o durumdaysa olay yine de geçmişte görünür. */
    private void advanceOrNote(Order order, OrderStatus target, String note) {
        if (order.getStatus() == target) {
            addHistory(order, target, target, note);
        } else {
            advance(order, target, note);
        }
    }

    private void advance(Order order, OrderStatus target, String note) {
        if (!OPEN.contains(order.getStatus())) {
            logger.info("Sipariş {} {} durumunda kaldı: {}", order.getOrderNumber(), order.getStatus(), note);
            return;
        }
        if (target == OrderStatus.DELIVERED) {
            // Durumdan önce: payı kayıtlı olmayan eski sipariş ancak açıkken okunabilir. Açık pay
            // kalmadığı için stok yeniden düşmez, yalnızca kapıda ödeme kapanır.
            orderDelivery.applyDeliveredEffects(order, CurrentUser.usernameOrSystem(),
                OrderAllocationService.SHIPMENT_SOURCE);
            order.setActualDeliveryDate(LocalDate.now());
        }
        walkTo(order, target, note);
    }

    /** Siparişi izin verilen geçişlerle hedefe götürür, her adımı geçmişe yazar. */
    private void walkTo(Order order, OrderStatus target, String note) {
        List<OrderStatus> path = statusPath(order.getStatus(), target);
        if (path.isEmpty()) {
            logger.info("Sipariş {} {} durumunda kaldı, {} durumuna geçiş yok",
                order.getOrderNumber(), order.getStatus(), target);
            return;
        }
        for (OrderStatus next : path) {
            OrderStatus previous = order.getStatus();
            order.setStatus(next);
            addHistory(order, previous, next, note);
        }
        orders.save(order);
    }

    private void addHistory(Order order, OrderStatus from, OrderStatus to, String note) {
        statusHistory.save(OrderStatusHistoryFactory.create(order, from, to,
            CurrentUser.usernameOrSystem(), OrderAllocationService.SHIPMENT_SOURCE, note));
    }

    /** En kısa geçiş dizisi; hedefe ulaşılamıyorsa ya da zaten oradaysa boş. */
    private static List<OrderStatus> statusPath(OrderStatus from, OrderStatus target) {
        Map<OrderStatus, OrderStatus> cameFrom = new EnumMap<>(OrderStatus.class);
        Deque<OrderStatus> queue = new ArrayDeque<>(List.of(from));
        while (!queue.isEmpty() && !cameFrom.containsKey(target)) {
            OrderStatus current = queue.poll();
            for (OrderStatus next : OrderStatusMachine.getAllowedTransitions(current)) {
                if (next != from && cameFrom.putIfAbsent(next, current) == null) queue.add(next);
            }
        }
        LinkedList<OrderStatus> path = new LinkedList<>();
        for (OrderStatus step = target; cameFrom.containsKey(step); step = cameFrom.get(step)) {
            path.addFirst(step);
        }
        return path;
    }
}
