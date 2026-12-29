package com.warehouse.dto;

import com.warehouse.dto.StockReservationBreakdownDto.Line;

import java.time.LocalDate;
import java.util.List;

/**
 * Söz verilmiş ama rafta olmayan mal.
 *
 * @param earliestDelivery bekleyenlerin en yakın teslim tarihi; hiçbirinin tarihi yoksa {@code null}
 * @param holders          rezerveyi tutan açık sipariş ve sevkiyatlar
 * @param consigned        emanete ayrılan adet; eksiğe girer ama rezerve değildir
 * @param unexplained      rezervenin sahibi bulunamayan kısmı
 */
public record SupplyNeedDto(Long stockId, StockDto.ProductDto product, StockDto.WarehouseDto warehouse, int missing,
                            LocalDate earliestDelivery, List<Line> holders, int consigned, int unexplained) {}
