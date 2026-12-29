package com.warehouse.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Bir stok satırının rezervesini kimin tuttuğu.
 *
 * @param unexplained rezervenin hiçbir siparişe ya da sevkiyata bağlanamayan kısmı
 */
public record StockReservationBreakdownDto(int reserved, int unexplained, List<Line> lines) {

    public enum Source { ORDER, SCHEDULED, IN_TRANSIT }

    /**
     * @param reference    sipariş numarası; sevkiyatta makbuz numarası, makbuzu yoksa sevkiyat numarası
     * @param deliveryDate malın teslim edileceği gün; bilinmiyorsa {@code null}
     */
    public record Line(Source source, String reference, String customerName, int quantity,
                       LocalDate deliveryDate) {}
}
