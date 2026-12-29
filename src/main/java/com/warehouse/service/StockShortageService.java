package com.warehouse.service;

import com.warehouse.dto.CountedList;
import com.warehouse.dto.NegativeStockDto;
import com.warehouse.dto.NegativeStockDto.Receipt;
import com.warehouse.dto.StockDto;
import com.warehouse.dto.StockReservationBreakdownDto.Line;
import com.warehouse.dto.SupplyNeedDto;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.StockTransferItemRepository;
import com.warehouse.repository.StockTransferItemRepository.ShortExit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static java.util.stream.Collectors.groupingBy;

/**
 * Eksiğin iki ayrı listesi: tedarik edilecek mal ve kaydı kontrol edilecek mal.
 *
 * <p>Rezerve karşılanmıyorsa mal alınmalı, stok 0'ın altındaysa girişi ya da sayımı eksiktir. Bir
 * satır ikisinde birden olabilir: eksi stok, bekleyen siparişin malını getirmez.</p>
 */
@Service
public class StockShortageService {

    private static final int MAX_PAGE_SIZE = 200;

    private static final Comparator<SupplyNeedDto> SOONEST_FIRST = Comparator
        .comparing(SupplyNeedDto::earliestDelivery, Comparator.nullsLast(Comparator.naturalOrder()))
        .thenComparing(SupplyNeedDto::missing, Comparator.reverseOrder())
        .thenComparing(SupplyNeedDto::stockId);

    private final StockRepository stocks;
    private final StockTransferItemRepository shipmentItems;
    private final StockReservationService reservations;

    public StockShortageService(StockRepository stocks, StockTransferItemRepository shipmentItems,
                                StockReservationService reservations) {
        this.stocks = stocks;
        this.shipmentItems = shipmentItems;
        this.reservations = reservations;
    }

    /** Sıra, rezerveyi tutanların tarihine bağlı olduğu için sayfa ancak hepsi hesaplanınca ayrılır. */
    @Transactional(readOnly = true)
    public CountedList<SupplyNeedDto> supplyNeeds(int page, int size) {
        List<Stock> rows = stocks.findPromisedBeyondShelf();
        Map<Long, List<Line>> holders = reservations.holdersOf(rows.stream().map(Stock::getId).toList());
        Pageable requested = pageOf(page, size);
        List<SupplyNeedDto> items = rows.stream()
            .map(row -> supplyNeed(row, holders.getOrDefault(row.getId(), List.of())))
            .sorted(SOONEST_FIRST)
            .skip(requested.getOffset()).limit(requested.getPageSize()).toList();
        return new CountedList<>(rows.size(), items);
    }

    @Transactional(readOnly = true)
    public CountedList<NegativeStockDto> negativeStocks(int page, int size) {
        Page<Stock> rows = stocks.findBelowZero(pageOf(page, size));
        if (rows.isEmpty()) return new CountedList<>(rows.getTotalElements(), List.of());
        Map<Long, List<ShortExit>> exits = shipmentItems
            .findExitsBelowZero(rows.map(Stock::getId).getContent()).stream()
            .collect(groupingBy(ShortExit::getStockId));
        List<NegativeStockDto> items = rows.map(row -> {
            int missing = -row.getQuantity();
            return new NegativeStockDto(row.getId(), productOf(row), warehouseOf(row), missing,
                receiptsCovering(missing, exits.getOrDefault(row.getId(), List.of())));
        }).getContent();
        return new CountedList<>(rows.getTotalElements(), items);
    }

    private static SupplyNeedDto supplyNeed(Stock row, List<Line> holders) {
        int reserved = orZero(row.getReservedQuantity());
        int consigned = orZero(row.getConsignedQuantity());
        int held = holders.stream().mapToInt(Line::quantity).sum();
        LocalDate earliest = holders.stream().map(Line::deliveryDate).filter(Objects::nonNull)
            .min(Comparator.naturalOrder()).orElse(null);
        return new SupplyNeedDto(row.getId(), productOf(row), warehouseOf(row),
            reserved + consigned - Math.max(0, orZero(row.getQuantity())), earliest, holders, consigned,
            Math.max(0, reserved - held));
    }

    /**
     * Aynı makbuzun kalemleri birleşir; eksik karşılanınca daha eski makbuza bakılmaz. Arada giriş
     * yapıldıysa makbuzun kendi eksiği bugünkünden büyüktür, yalnızca hâlâ açık olan adedi yazılır.
     */
    private static List<Receipt> receiptsCovering(int missing, List<ShortExit> newestFirst) {
        Map<Long, Receipt> receipts = new LinkedHashMap<>();
        int uncovered = missing;
        for (ShortExit exit : newestFirst) {
            if (uncovered == 0) break;
            int units = Math.min(uncovered, exit.getUnits());
            uncovered -= units;
            receipts.merge(exit.getTransferId(),
                new Receipt(exit.getReceiptNo(), exit.getTransferId(), units,
                    exit.getCompletedAt().toLocalDate()),
                (first, next) -> new Receipt(first.receiptNo(), first.transferId(),
                    first.quantity() + next.quantity(), first.date()));
        }
        return new ArrayList<>(receipts.values());
    }

    private static Pageable pageOf(int page, int size) {
        return PageRequest.of(Math.max(0, page), Math.clamp(size, 1, MAX_PAGE_SIZE));
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static StockDto.ProductDto productOf(Stock row) {
        Product product = row.getProduct();
        StockDto.ProductDto dto = new StockDto.ProductDto();
        dto.id = product.getId();
        dto.name = product.getName();
        dto.sku = product.getSku();
        return dto;
    }

    private static StockDto.WarehouseDto warehouseOf(Stock row) {
        Warehouse warehouse = row.getWarehouse();
        StockDto.WarehouseDto dto = new StockDto.WarehouseDto();
        dto.id = warehouse.getId();
        dto.name = warehouse.getName();
        dto.location = warehouse.getLocation();
        dto.warehouseType = warehouse.getWarehouseType() == null ? null : warehouse.getWarehouseType().name();
        return dto;
    }
}
