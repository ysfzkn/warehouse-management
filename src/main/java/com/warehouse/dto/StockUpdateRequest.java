package com.warehouse.dto;

import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;

import java.time.LocalDate;

/**
 * Stok kaydı düzenleme isteği. Gönderilmeyen alan boş kalır ve kayıtta değişmez.
 *
 * <p>İstek doğrudan {@link Stock} olarak okunurken gönderilmeyen adetler o sınıfın varsayılanı olan
 * 0'ı alıyordu; ayar ekranından not kaydetmek satırın rezervesini siliyordu. Stok miktarı burada
 * bilerek yok: yalnızca ekleme ve çıkarma uçları değiştirir.</p>
 */
public record StockUpdateRequest(
        Reference product,
        Reference warehouse,
        Integer minStockLevel,
        Integer reservedQuantity,
        Integer consignedQuantity,
        String additionNote,
        String customerName,
        String customerPhone,
        String irsaliyeNo,
        LocalDate irsaliyeDate) {

    public record Reference(Long id) {}

    public Stock toStockDetails() {
        Stock details = new Stock();
        if (product != null) {
            Product target = new Product();
            target.setId(product.id());
            details.setProduct(target);
        }
        if (warehouse != null) {
            Warehouse target = new Warehouse();
            target.setId(warehouse.id());
            details.setWarehouse(target);
        }
        details.setMinStockLevel(minStockLevel);
        details.setReservedQuantity(reservedQuantity);
        details.setConsignedQuantity(consignedQuantity);
        details.setAdditionNote(additionNote);
        details.setCustomerName(customerName);
        details.setCustomerPhone(customerPhone);
        details.setIrsaliyeNo(irsaliyeNo);
        details.setIrsaliyeDate(irsaliyeDate);
        return details;
    }
}
