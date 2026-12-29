package com.warehouse.service;

import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.StockShortageDto;
import com.warehouse.enums.ShortagePolicy;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.StockShortageException;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.service.HandoverShortageCalculator.Demand;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Bir çıkışın stok eksiğini geçip geçemeyeceği: kural ve kullanıcının onayladığı adetler.
 *
 * <p>Onay ancak satırlar kilitlendikten sonra anlamlıdır; önce bakılsaydı araya giren bir çıkış,
 * kullanıcının görmediği bir eksiği onaylanmış sayardı.</p>
 */
public record ShortageApproval(ShortagePolicy policy, List<AcknowledgedShortage> acknowledged) {

    /** Stok yetmezse çıkış durur. */
    public static ShortageApproval none() {
        return new ShortageApproval(ShortagePolicy.REJECT, List.of());
    }

    /** @param acknowledged istekte onay yoksa {@code null} olabilir */
    public static ShortageApproval of(List<AcknowledgedShortage> acknowledged) {
        return new ShortageApproval(ShortagePolicy.ALLOW, acknowledged == null ? List.of() : acknowledged);
    }

    /**
     * Eksik varsa ve geçilemiyorsa çıkışı durdurur. Emanet depoda onaya bakılmaz: o mal belli bir
     * müşterinindir.
     */
    public void require(List<Demand> demands) {
        List<StockShortageDto> shortages = HandoverShortageCalculator.calculate(demands);
        shortages.stream()
            .filter(shortage -> policy == ShortagePolicy.REJECT || shortage.blockedByConsignment())
            .findFirst().ifPresent(ShortageApproval::refuse);
        if (!covers(shortages)) throw new StockShortageException(shortages);
    }

    private boolean covers(List<StockShortageDto> shortages) {
        Map<Long, Long> approved = acknowledged.stream().collect(Collectors.groupingBy(
            AcknowledgedShortage::productId, Collectors.summingLong(AcknowledgedShortage::quantity)));
        Map<Long, Long> actual = shortages.stream().collect(Collectors.groupingBy(
            StockShortageDto::productId, Collectors.summingLong(StockShortageDto::shortage)));
        return actual.entrySet().stream()
            .allMatch(entry -> entry.getValue() <= approved.getOrDefault(entry.getKey(), 0L));
    }

    /** Genel mesaj hangi kalemin yetmediğini söylemiyor; kullanıcı hangisini azaltacağını bilmeli. */
    private static void refuse(StockShortageDto shortage) {
        throw new WarehouseManagementException(ErrorCode.INSUFFICIENT_STOCK,
            String.format("%s için %s deposunda yeterli stok yok (kullanılabilir: %d, gereken: %d).",
                shortage.productName(), shortage.warehouseName(),
                Math.max(0, shortage.available()), shortage.requested()));
    }
}
