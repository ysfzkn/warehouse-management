package com.warehouse.service;

import com.warehouse.constants.ErrorMessages;
import com.warehouse.constants.NotificationMessages;
import com.warehouse.dto.NotificationRequest;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.enums.DomainEntityType;
import com.warehouse.util.CurrentUser;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Stoğu eksiye düşüren çıkışın yönetici bildirimi.
 *
 * <p>Makbuz yeni kesilirken numarası sevkiyattan sonra belli olur; bildirimi bu yüzden iki ayrı
 * servis gönderir, metni tek yerde durur.</p>
 */
public final class ShortageNotice {

    private ShortageNotice() {
        throw new UnsupportedOperationException(ErrorMessages.UTIL_CLASS_INSTANTIATION);
    }

    /** Sevkiyatın kalemlerinin stoğu sıfırın altına ittiği toplam adet. */
    public static int unitsBelowZero(List<StockTransferItem> items) {
        return items.stream().mapToInt(StockTransferItem::getShortageQuantity).sum();
    }

    /**
     * @param receiptNo makbuzu kesilmemiş sevkiyatta {@code null}; metinde transfer numarası yazar
     * @return çıkış stoğu eksiye düşürmediyse boş
     */
    public static Optional<NotificationRequest> of(StockTransfer transfer, String receiptNo) {
        int units = unitsBelowZero(transfer.getItems());
        if (units == 0) return Optional.empty();
        String document = receiptNo != null
            ? receiptNo + " numaralı makbuz" : "#" + transfer.getId() + " numaralı transfer";
        Long warehouseId = transfer.getSourceWarehouse().getId();
        String warehouseName = transfer.getSourceWarehouse().getName();
        return Optional.of(NotificationRequest.builder()
            .title(NotificationMessages.STOCK_BELOW_ZERO_TITLE)
            .message(String.format("%s, %s deposunda stoğu eksiye düşürdü. %s. Girişi unutulmuş mal olup "
                + "olmadığını kontrol edin.", document, warehouseName, describe(transfer.getItems())))
            .entityType(DomainEntityType.StockTransfer.name())
            .entityId(transfer.getId())
            .actor(CurrentUser.usernameOrSystem())
            .warehouseId(warehouseId)
            .warehouseName(warehouseName)
            .sourceWarehouseId(warehouseId)
            .sourceWarehouseName(warehouseName)
            .quantity(units)
            .build());
    }

    private static String describe(List<StockTransferItem> items) {
        return items.stream().filter(item -> item.getShortageQuantity() > 0)
            .map(item -> item.getProduct().getName() + ": " + item.getShortageQuantity() + " adet")
            .collect(Collectors.joining(", "));
    }
}
