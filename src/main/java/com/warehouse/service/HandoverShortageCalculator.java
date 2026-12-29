package com.warehouse.service;

import com.warehouse.constants.ErrorMessages;
import com.warehouse.dto.StockShortageDto;
import com.warehouse.entity.Stock;
import com.warehouse.enums.WarehouseType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Depo çıkışında stoğun yetmediği adet.
 *
 * <p>Eksik kalem kalem değil satır satır hesaplanır: aynı ürün makbuzda iki kez yazıldıysa her
 * kalem tek başına yeter görünüp birlikte stoğu eksiye düşürebilir. Veritabanına dokunmaz; yeni
 * makbuz, düzeltme ve teslimat kapatma aynı hesabı kullanır.</p>
 */
public final class HandoverShortageCalculator {

    private HandoverShortageCalculator() {
        throw new UnsupportedOperationException(ErrorMessages.UTIL_CLASS_INSTANTIATION);
    }

    /**
     * Bir kalemin bir stok satırından istediği adet.
     *
     * @param row malın çıkacağı satır; ürünün depoda kaydı yoksa henüz kaydedilmemiş, 0 adetli satır
     * @param ownClaim satırın rezervesinde bu kaleme ait adet: siparişin payı ve bu sevkiyatın
     *                 kendi rezervesi. Kalemler toplandığı için aynı pay iki kaleme birden yazılmaz.
     *                 Toplamın yalnızca satırda hâlâ rezerve duran kadarı sayılır: rezerve elle ya
     *                 da Excel'le düşürülünce pay açık kalır, fazlası olmayan malı var gösterirdi.
     */
    public record Demand(Stock row, int quantity, int ownClaim) {}

    /** Numarası olmayan satırlar birbirinden ürün ve depoyla ayrılır. */
    private record RowKey(Long stockId, Long productId, Long warehouseId) {

        static RowKey of(Demand demand) {
            Stock row = demand.row();
            return new RowKey(row.getId(), row.getProduct().getId(), row.getWarehouse().getId());
        }
    }

    /** Yalnızca yetmeyen satırlar, makbuzdaki sırayla. */
    public static List<StockShortageDto> calculate(List<Demand> demands) {
        Map<RowKey, List<Demand>> byRow = demands.stream()
            .collect(Collectors.groupingBy(RowKey::of, LinkedHashMap::new, Collectors.toList()));
        return byRow.values().stream()
            .map(HandoverShortageCalculator::judge)
            .filter(result -> result.shortage() > 0)
            .toList();
    }

    private static StockShortageDto judge(List<Demand> demandsOnRow) {
        Stock row = demandsOnRow.getFirst().row();
        int available = row.getAvailableQuantity() + claimStillReserved(row, demandsOnRow);
        // İstekte üst sınır yok; int toplamı taşarsa eksik 0 görünürdü.
        int requested = Math.clamp(demandsOnRow.stream().mapToLong(Demand::quantity).sum(), 0, Integer.MAX_VALUE);
        int shortage = Math.max(0, requested - Math.max(0, available));
        return new StockShortageDto(row.getId(), row.getProduct().getId(), row.getProduct().getName(),
            row.getWarehouse().getName(), available, requested, shortage, Math.max(0, row.getQuantity()),
            row.getWarehouse().getWarehouseType() == WarehouseType.EMANET_DEPO);
    }

    private static int claimStillReserved(Stock row, List<Demand> demandsOnRow) {
        int reserved = row.getReservedQuantity() != null ? Math.max(0, row.getReservedQuantity()) : 0;
        return Math.clamp(demandsOnRow.stream().mapToLong(Demand::ownClaim).sum(), 0, reserved);
    }
}
