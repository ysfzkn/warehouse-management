package com.warehouse.exception;

import com.warehouse.dto.StockShortageDto;
import lombok.Getter;

import java.util.List;

/** Çıkış onay bekliyor: stok yetmiyor ve kullanıcı bu eksiği henüz onaylamadı. */
@Getter
public class StockShortageException extends WarehouseManagementException {

    private final transient List<StockShortageDto> shortages;

    public StockShortageException(List<StockShortageDto> shortages) {
        super(ErrorCode.STOCK_SHORTAGE_CONFIRMATION_REQUIRED);
        this.shortages = List.copyOf(shortages);
    }
}
