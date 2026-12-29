package com.warehouse.util;

import com.warehouse.entity.Stock;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.constants.ErrorMessages;

/**
 * Utility class for stock quantity validation operations.
 */
public final class StockQuantityValidator {

    private StockQuantityValidator() {
        throw new UnsupportedOperationException(ErrorMessages.UTIL_CLASS_INSTANTIATION);
    }

    /**
     * Validates that available stock quantity is sufficient.
     *
     * @param stock the stock to validate
     * @param requestedQuantity the requested quantity
     * @throws WarehouseManagementException if stock is insufficient
     */
    public static void validateSufficientStock(Stock stock, Integer requestedQuantity) {
        Integer availableQuantity = stock.getAvailableQuantity();
        if (availableQuantity < requestedQuantity) {
            throw new WarehouseManagementException(ErrorCode.INSUFFICIENT_STOCK,
                String.format(ErrorMessages.INSUFFICIENT_STOCK_DETAIL, availableQuantity, requestedQuantity));
        }
    }

    /**
     * Validates that reserved stock quantity is sufficient.
     *
     * @param stock the stock to validate
     * @param requestedQuantity the requested quantity to release
     * @throws WarehouseManagementException if reserved stock is insufficient
     */
    public static void validateSufficientReservedStock(Stock stock, Integer requestedQuantity) {
        Integer reservedQuantity = stock.getReservedQuantity();
        if (reservedQuantity == null || reservedQuantity < requestedQuantity) {
            throw new WarehouseManagementException(ErrorCode.INSUFFICIENT_RESERVED_STOCK);
        }
    }

    /**
     * Refuses an edit that creates or deepens a shortage. A row that is already short may still
     * be saved, otherwise its note or minimum level could not be changed until goods arrive.
     *
     * @param availableBefore available quantity before the edit
     * @param after the stock with the edit applied
     * @throws WarehouseManagementException if less is available than before and it is below zero
     */
    public static void validateNotWorse(int availableBefore, Stock after) {
        int available = after.getAvailableQuantity();
        if (available < 0 && available < availableBefore) {
            throw new WarehouseManagementException(ErrorCode.INSUFFICIENT_STOCK);
        }
    }
}

