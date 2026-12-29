package com.warehouse.service;

import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.WarehouseType;
import com.warehouse.repository.StockRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Çıktığı satır silinmiş malın iadede döneceği satır. Mal raftadır; satır olmasa da sayılmalıdır.
 * Sevkiyat iadesi ile site iadesi aynı yeri bulsun diye tek yerdedir.
 */
@Component
public class ReturnStockRows {

    private final StockRepository stocks;

    public ReturnStockRows(StockRepository stocks) {
        this.stocks = stocks;
    }

    /**
     * Ürünün o depodaki satırı; yoksa 0 adetle açılır. Emanet depoda yalnızca {@code owner} adına
     * olan satır kullanılır: öbürleri başka müşterilerin malıdır.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Stock findOrOpen(Product product, Warehouse warehouse, String owner, String ownerPhone) {
        if (warehouse.getWarehouseType() != WarehouseType.EMANET_DEPO) {
            return stocks.findByProductAndWarehouse(product, warehouse)
                .orElseGet(() -> stocks.save(new Stock(product, warehouse, 0)));
        }
        return stocks.findByProductAndWarehouseAndCustomerName(product, warehouse, owner).orElseGet(() -> {
            Stock row = new Stock(product, warehouse, 0);
            row.setCustomerName(owner);
            row.setCustomerPhone(ownerPhone);
            return stocks.save(row);
        });
    }
}
