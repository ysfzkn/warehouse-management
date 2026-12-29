package com.warehouse.service;

import com.warehouse.dto.StockReservationBreakdownDto;
import com.warehouse.dto.StockReservationBreakdownDto.Line;
import com.warehouse.dto.StockReservationBreakdownDto.Source;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Stock;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.DeliveryReceiptRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.StockTransferItemRepository;
import com.warehouse.repository.StockTransferItemRepository.HeldByShipment;
import com.warehouse.repository.StockTransferItemRepository.PlannedForOrder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bir stok satırının rezervesini kimin tuttuğu.
 *
 * <p>Rezerve tek bir sayı olarak duruyor; arkasında siparişler, ileri tarihli çıkışlar ve yoldaki
 * transferler var. Sevkiyatın siparişten sahiplendiği adet yalnızca siparişte sayılır.</p>
 */
@Service
public class StockReservationService {

    private final OrderAllocationService orderAllocations;
    private final StockTransferItemRepository shipmentItems;
    private final DeliveryReceiptRepository receipts;
    private final StockRepository stocks;

    public StockReservationService(OrderAllocationService orderAllocations,
                                   StockTransferItemRepository shipmentItems,
                                   DeliveryReceiptRepository receipts, StockRepository stocks) {
        this.orderAllocations = orderAllocations;
        this.shipmentItems = shipmentItems;
        this.receipts = receipts;
        this.stocks = stocks;
    }

    @Transactional(readOnly = true)
    public StockReservationBreakdownDto breakdown(Long stockId) {
        Stock stock = stocks.findById(stockId)
            .orElseThrow(() -> new WarehouseManagementException(ErrorCode.STOCK_NOT_FOUND));
        int reserved = stock.getReservedQuantity() == null ? 0 : stock.getReservedQuantity();
        List<Line> lines = holdersOf(List.of(stockId)).getOrDefault(stockId, List.of());
        int explained = lines.stream().mapToInt(Line::quantity).sum();
        // Rezerve elle ya da Excel'le düşürüldüyse sahipleri sayıyı aşabilir; o zaman sahipsiz adet yoktur.
        return new StockReservationBreakdownDto(reserved, Math.max(0, reserved - explained), lines);
    }

    /**
     * Birden çok satırın rezervesini tutanlar, satır numarasıyla: önce siparişler, sonra
     * sevkiyatlar, eskiden yeniye. Kimsenin tutmadığı satır sonuçta yer almaz. Sorgu sayısı satır
     * sayısıyla artmaz.
     */
    @Transactional(readOnly = true)
    public Map<Long, List<Line>> holdersOf(Collection<Long> stockIds) {
        if (stockIds.isEmpty()) return Map.of();
        Map<Holder, Line> lines = new LinkedHashMap<>();
        List<OrderStockAllocation> shares = orderAllocations.viewOpenSharesOnRows(stockIds);
        Map<OrderOnRow, LocalDate> deliveryDays = deliveryDaysOf(shares);
        for (OrderStockAllocation share : shares) {
            Order order = share.getOrderItem().getOrder();
            add(lines, new Holder(share.getStockId(), Source.ORDER, order.getId()), new Line(Source.ORDER,
                order.getOrderNumber(), order.getCustomer().getFirstName() + " " + order.getCustomer().getLastName(),
                share.remaining(), deliveryDays.get(OrderOnRow.of(share))));
        }
        List<HeldByShipment> shipments = shipmentItems.findReservationsOnTheRoad(stockIds);
        Map<Long, String> receiptNumbers = receiptNumbersOf(shipments);
        for (HeldByShipment held : shipments) {
            Source source = held.getScheduledDeliveryAt() == null ? Source.IN_TRANSIT : Source.SCHEDULED;
            String reference = receiptNumbers.getOrDefault(held.getTransferId(), "#" + held.getTransferId());
            add(lines, new Holder(held.getStockId(), source, held.getTransferId()),
                new Line(source, reference, held.getCustomerName(), held.getUnits(),
                    source == Source.SCHEDULED ? held.getScheduledDeliveryAt().toLocalDate() : null));
        }
        Map<Long, List<Line>> byRow = new HashMap<>();
        lines.forEach((holder, line) ->
            byRow.computeIfAbsent(holder.stockId(), id -> new ArrayList<>()).add(line));
        return byRow;
    }

    /** Aynı satırı birkaç kalemle tutan sipariş ya da sevkiyat tek satırda toplanır. */
    private record Holder(Long stockId, Source source, Long id) {}

    private static void add(Map<Holder, Line> lines, Holder holder, Line line) {
        lines.merge(holder, line, (first, next) -> new Line(first.source(), first.reference(),
            first.customerName(), first.quantity() + next.quantity(), first.deliveryDate()));
    }

    /** Siparişin bir satırdaki payı; satır ürünü de belirler. */
    private record OrderOnRow(Long orderId, Long stockId) {
        static OrderOnRow of(OrderStockAllocation share) {
            return new OrderOnRow(share.getOrderItem().getOrder().getId(), share.getStockId());
        }
    }

    /**
     * Payların en erken teslim günü; tarihi bilinmeyen pay sonuçta yer almaz. Siparişe bağlı planın
     * adedini sipariş tutar, tarihi buradan gelmezse listede hiç görünmez. Plan payın yalnızca bir
     * kısmını kapsıyorsa kalanı hâlâ siparişin kendi tarihinde beklenir.
     */
    private Map<OrderOnRow, LocalDate> deliveryDaysOf(List<OrderStockAllocation> shares) {
        Map<OrderOnRow, LocalDate> days = new HashMap<>();
        if (shares.isEmpty()) return days;
        Map<OrderOnRow, Integer> unplanned = new HashMap<>();
        shares.forEach(share -> unplanned.merge(OrderOnRow.of(share), share.remaining(), Integer::sum));
        List<Long> orderIds = shares.stream().map(share -> share.getOrderItem().getOrder().getId()).distinct().toList();
        for (PlannedForOrder plan : shipmentItems.findPlannedDeliveries(orderIds)) {
            OrderOnRow key = new OrderOnRow(plan.getOrderId(), plan.getStockId());
            days.put(key, plan.getDeliveryAt().toLocalDate());
            unplanned.merge(key, -plan.getUnits().intValue(), Integer::sum);
        }
        for (OrderStockAllocation share : shares) {
            LocalDate ownDay = share.getOrderItem().getOrder().getEstimatedDeliveryDate();
            OrderOnRow key = OrderOnRow.of(share);
            if (ownDay != null && unplanned.get(key) > 0) {
                days.merge(key, ownDay, (planned, own) -> own.isBefore(planned) ? own : planned);
            }
        }
        return days;
    }

    private Map<Long, String> receiptNumbersOf(List<HeldByShipment> shipments) {
        Map<Long, String> numbers = new HashMap<>();
        if (shipments.isEmpty()) return numbers;
        List<Long> transferIds = shipments.stream().map(HeldByShipment::getTransferId).distinct().toList();
        receipts.findByTransferIdIn(transferIds).forEach(receipt ->
            numbers.put(receipt.getTransfer().getId(), receipt.getReceiptNo()));
        return numbers;
    }
}
