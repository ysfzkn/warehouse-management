package com.warehouse.service;

import com.warehouse.dto.StockShortageDto;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.WarehouseType;
import com.warehouse.service.HandoverShortageCalculator.Demand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.warehouse.service.HandoverShortageCalculator.calculate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Depo çıkışında kullanıcıya sorulan eksik adet. Fazla hesaplanırsa siparişin kendi malı çıkışı
 * engeller; az hesaplanırsa stok kimseye sorulmadan eksiye düşer.
 */
class HandoverShortageCalculatorTest {

    private static final long WASHER = 10L;
    private static final long FRIDGE = 11L;

    private final Warehouse store = warehouse(1L, WarehouseType.STANDART);

    @Test
    @DisplayName("1 var, 3 çıkıyor: 2 eksik")
    void missingPartIsReported() {
        Stock row = row(100L, WASHER, store, 1, 0);

        assertThat(calculate(List.of(new Demand(row, 3, 0)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 1", 1, 3, 2, 1, false));
    }

    @Test
    @DisplayName("Zaten -3 olan satırdan 2 çıkıyor: yalnızca yeni 2 adet sorulur, rafta 0 görünür")
    void alreadyNegativeRowReportsOnlyTheNewPart() {
        Stock row = row(100L, WASHER, store, -3, 0);

        assertThat(calculate(List.of(new Demand(row, 2, 0)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 1", -3, 2, 2, 0, false));
    }

    @Test
    @DisplayName("Siparişin kendi ayırdığı mal eksik sayılmaz")
    void ownReservationIsNotAShortage() {
        Stock row = row(100L, WASHER, store, 2, 2);

        assertThat(calculate(List.of(new Demand(row, 2, 2)))).isEmpty();
    }

    @Test
    @DisplayName("Raftaki mal başkasına da ayrılmışsa çıkan adet eksiktir, rafta 2 görünür")
    void unitsHeldForSomeoneElseAreAShortage() {
        Stock row = row(100L, WASHER, store, 2, 4);

        assertThat(calculate(List.of(new Demand(row, 2, 2)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 1", 0, 2, 2, 2, false));
    }

    @Test
    @DisplayName("Emanete ayrılan mal kullanılabilir sayılmaz")
    void consignedUnitsAreNotAvailable() {
        Stock row = row(100L, WASHER, store, 3, 0);
        row.setConsignedQuantity(2);

        assertThat(calculate(List.of(new Demand(row, 3, 0)))).extracting(StockShortageDto::shortage)
            .containsExactly(2);
    }

    @Test
    @DisplayName("Aynı ürün iki satırda: tek tek yeten adetler birlikte yetmiyor")
    void sameProductOnTwoLinesIsAddedUp() {
        Stock row = row(100L, WASHER, store, 3, 0);

        assertThat(calculate(List.of(new Demand(row, 2, 0), new Demand(row, 2, 0)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 1", 3, 4, 1, 3, false));
    }

    @Test
    @DisplayName("İki satırın kendi rezerveleri de toplanır")
    void claimsOfTwoLinesAreAddedUp() {
        Stock row = row(100L, WASHER, store, 4, 4);

        assertThat(calculate(List.of(new Demand(row, 2, 2), new Demand(row, 2, 2)))).isEmpty();
    }

    @Test
    @DisplayName("Rezervesi elle ya da Excel'le sıfırlanmış satırda siparişin payı fazladan mal sayılmaz")
    void claimBeyondTheReservationAddsNoUnits() {
        Stock row = row(100L, WASHER, store, 1, 0);

        assertThat(calculate(List.of(new Demand(row, 2, 2)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 1", 1, 2, 1, 1, false));
    }

    @Test
    @DisplayName("Pay, rezervenin kalan kısmı kadar sayılır")
    void claimCountsUpToWhatIsStillReserved() {
        Stock row = row(100L, WASHER, store, 2, 1);

        assertThat(calculate(List.of(new Demand(row, 2, 2)))).isEmpty();
        assertThat(calculate(List.of(new Demand(row, 3, 2)))).extracting(StockShortageDto::shortage)
            .containsExactly(1);
    }

    @Test
    @DisplayName("Aynı pay iki satıra birden yazılsa da raftaki maldan fazlası var sayılmaz")
    void claimRepeatedOnTwoLinesDoesNotHideTheShortage() {
        Stock row = row(100L, WASHER, store, 2, 2);

        assertThat(calculate(List.of(new Demand(row, 2, 2), new Demand(row, 2, 2)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 1", 2, 4, 2, 2, false));
    }

    @Test
    @DisplayName("Rezervesi sıfırlanmış emanet satırında pay, eksiye düşme yasağını aşamaz")
    void claimBeyondTheReservationIsBlockedInConsignment() {
        Stock row = row(100L, WASHER, warehouse(2L, WarehouseType.EMANET_DEPO), 1, 0);

        assertThat(calculate(List.of(new Demand(row, 2, 2)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 2", 1, 2, 1, 1, true));
    }

    @Test
    @DisplayName("Toplamı int sınırını aşan adetler eksiği gizlemez")
    void hugeQuantitiesDoNotWrapAround() {
        Stock row = row(100L, WASHER, store, 3, 0);
        Demand huge = new Demand(row, Integer.MAX_VALUE, 0);

        assertThat(calculate(List.of(huge, huge))).extracting(StockShortageDto::requested)
            .containsExactly(Integer.MAX_VALUE);
    }

    @Test
    @DisplayName("Bir ürünün eksiği başka ürünün fazlasıyla kapanmaz")
    void rowsAreJudgedSeparately() {
        Stock plenty = row(100L, WASHER, store, 9, 0);
        Stock none = row(101L, FRIDGE, store, 0, 0);

        assertThat(calculate(List.of(new Demand(plenty, 1, 0), new Demand(none, 1, 0))))
            .extracting(StockShortageDto::stockId, StockShortageDto::shortage)
            .containsExactly(tuple(101L, 1));
    }

    @Test
    @DisplayName("Emanet depoda eksik, onayla geçilemez olarak işaretlenir")
    void consignmentWarehouseIsBlocked() {
        Stock row = row(100L, WASHER, warehouse(2L, WarehouseType.EMANET_DEPO), 1, 0);

        assertThat(calculate(List.of(new Demand(row, 2, 0)))).containsExactly(
            new StockShortageDto(100L, WASHER, "Ürün 10", "Depo 2", 1, 2, 1, 1, true));
    }

    @Test
    @DisplayName("Emanet depoda iki müşterinin aynı ürünü birbirinin yerine sayılmaz")
    void consignmentRowsOfTwoCustomersStayApart() {
        Warehouse consignment = warehouse(2L, WarehouseType.EMANET_DEPO);
        Stock first = row(100L, WASHER, consignment, 1, 0);
        Stock second = row(101L, WASHER, consignment, 5, 0);

        assertThat(calculate(List.of(new Demand(first, 2, 0), new Demand(second, 2, 0))))
            .extracting(StockShortageDto::stockId, StockShortageDto::shortage)
            .containsExactly(tuple(100L, 1));
    }

    @Test
    @DisplayName("Henüz kaydedilmemiş satırlar ürün ve depoya göre ayrılır, numarası boş döner")
    void rowsNotSavedYetAreGroupedByProduct() {
        Demand washer = new Demand(row(null, WASHER, store, 0, 0), 2, 0);
        Demand fridge = new Demand(row(null, FRIDGE, store, 0, 0), 1, 0);
        Demand washerAgain = new Demand(row(null, WASHER, store, 0, 0), 1, 0);

        assertThat(calculate(List.of(washer, fridge, washerAgain))).containsExactly(
            new StockShortageDto(null, WASHER, "Ürün 10", "Depo 1", 0, 3, 3, 0, false),
            new StockShortageDto(null, FRIDGE, "Ürün 11", "Depo 1", 0, 1, 1, 0, false));
    }

    private static Warehouse warehouse(long id, WarehouseType type) {
        Warehouse warehouse = new Warehouse("Depo " + id, "Merkez");
        warehouse.setId(id);
        warehouse.setWarehouseType(type);
        return warehouse;
    }

    private static Stock row(Long id, long productId, Warehouse warehouse, int quantity, int reserved) {
        Product product = new Product();
        product.setId(productId);
        product.setName("Ürün " + productId);
        Stock row = new Stock(product, warehouse, quantity);
        row.setId(id);
        row.setReservedQuantity(reserved);
        return row;
    }
}
