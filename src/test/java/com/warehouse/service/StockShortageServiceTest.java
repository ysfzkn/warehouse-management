package com.warehouse.service;

import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.CountedList;
import com.warehouse.dto.NegativeStockDto;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.StockReservationBreakdownDto.Line;
import com.warehouse.dto.SupplyNeedDto;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferReturnReason;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Söz verilmiş ama rafta olmayan mal ile kaydı eksiye düşmüş mal ayrı listelerdir.
 *
 * <p>İkisi karışırsa depocu girişi unutulmuş malı tedarikçiden ister ya da tedarik edilecek malı
 * kayıt hatası sanır. Eksideki bir ürünün iki listede de görünmemesi tasarımda başarısızlık
 * sayılır. Listeler bütün depoları kapsadığı için testler yalnızca kendi satırlarına bakar.</p>
 */
class StockShortageServiceTest extends OrderReservationFixture {

    private static final int EVERYTHING = 200;

    @Autowired private StockShortageService shortages;
    @Autowired private OrderDeliveryService deliveryService;
    @Autowired private StockService stockService;
    @Autowired private EntityManagerFactory entityManagers;
    @Autowired private MockMvc mockMvc;

    @Test
    @DisplayName("Stok 0 iken ileri tarihli çıkış tarihiyle tedarik edilecekler arasına girer")
    void plannedExitWithoutStockIsASupplyNeed() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        LocalDateTime day = LocalDateTime.now().plusDays(3);
        String receiptNo = exit(washer, 3, day).receipt().getReceiptNo();

        SupplyNeedDto need = needOf(washer);
        assertThat(need.missing()).isEqualTo(3);
        assertThat(need.earliestDelivery()).isEqualTo(day.toLocalDate());
        assertThat(need.product().name).isEqualTo("Çamaşır Makinesi");
        assertThat(need.warehouse().id).isEqualTo(warehouseA.getId());
        assertThat(need.holders()).extracting(Line::reference, Line::quantity).containsExactly(tuple(receiptNo, 3));
        assertThat(need.unexplained()).isZero();
        assertThat(negativeRows()).doesNotContain(washer.getId());
    }

    @Test
    @DisplayName("Siparişin malı başkasına çıktıysa eksik o siparişin adıyla görünür")
    void goodsTakenFromAnOrderAppearUnderThatOrder() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 2, 2);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 2));
        exit(fridge, 2, null);

        SupplyNeedDto need = needOf(fridge);
        assertThat(need.missing()).isEqualTo(2);
        assertThat(need.holders()).extracting(Line::reference, Line::customerName, Line::quantity)
                .containsExactly(tuple(order.getOrderNumber(), "Ayşe Yılmaz", 2));
        assertThat(need.earliestDelivery()).isNull();
        assertThat(negativeRows()).doesNotContain(fridge.getId());
    }

    @Test
    @DisplayName("Şimdi çıkan malın eksiği makbuzuyla yalnızca eksi stokta görünür")
    void immediateShortageIsOnlyInTheNegativeList() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        ServiceHandoverService.Result issued = exit(washer, 3, null);

        NegativeStockDto negative = negativeOf(washer);
        assertThat(negative.missing()).isEqualTo(3);
        assertThat(negative.receipts())
                .containsExactly(new NegativeStockDto.Receipt(issued.receipt().getReceiptNo(),
                        issued.transfer().getId(), 3, LocalDate.now()));
        assertThat(suppliedRows()).doesNotContain(washer.getId());
    }

    @Test
    @DisplayName("Stok −3, rezerve 5 ise eksi 3 ve tedarik 5")
    void aRowCanBeInBothLists() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, -3, 5);

        assertThat(negativeOf(washer).missing()).isEqualTo(3);
        assertThat(needOf(washer).missing()).isEqualTo(5);
    }

    @Test
    @DisplayName("Rafta yetecek kadar mal varsa satır listede değildir; emanete ayrılan da sayılır")
    void onlyThePartThatIsNotOnTheShelfIsMissing() {
        Stock covered = stock(product("Fırın"), warehouseA, 5, 5);
        Stock overbooked = stock(product("Ocak"), warehouseA, 5, 4);
        jdbc.update("UPDATE stocks SET consigned_quantity = 3 WHERE id = ?", overbooked.getId());

        assertThat(suppliedRows()).doesNotContain(covered.getId());
        assertThat(needOf(overbooked).missing()).isEqualTo(2);
        assertThat(needOf(overbooked).consigned()).isEqualTo(3);
        assertThat(needOf(overbooked).unexplained()).as("emanet rezerve sayılmaz").isEqualTo(4);
    }

    @Test
    @DisplayName("En yakın teslim tarihi üstte, tarihsizler sonda")
    void earliestDeliveryComesFirstAndUndatedLast() {
        Stock undated = stock(product("Tarihsiz"), warehouseA, 0, 9);
        order(ayse, OrderStatus.PAID, share(undated, 9));
        Stock later = stock(product("Sonra"), warehouseA, 0, 0);
        exit(later, 1, LocalDateTime.now().plusDays(5));
        Stock sooner = stock(product("Önce"), warehouseA, 0, 0);
        exit(sooner, 1, LocalDateTime.now().plusDays(6));
        exit(sooner, 1, LocalDateTime.now().plusDays(2));

        assertThat(suppliedRows()).filteredOn(List.of(undated.getId(), later.getId(), sooner.getId())::contains)
                .containsExactly(sooner.getId(), later.getId(), undated.getId());
        assertThat(needOf(sooner).earliestDelivery()).isEqualTo(LocalDate.now().plusDays(2));
    }

    @Test
    @DisplayName("Siparişe bağlı planın tarihi, adedi sipariş tutsa da kaybolmaz")
    void aPlanLinkedToAnOrderStillGivesItsDate() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 0, 2);
        Stock other = stock(product("Fırın"), warehouseA, 0, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 2), share(other, 1));
        ServiceHandoverRequest request = request(fridge, 2, LocalDateTime.now().plusDays(4));
        request.setOrderId(order.getId());
        issue(request, fridge);

        assertThat(needOf(fridge).holders()).extracting(Line::reference).containsExactly(order.getOrderNumber());
        assertThat(needOf(fridge).earliestDelivery()).isEqualTo(LocalDate.now().plusDays(4));
        assertThat(needOf(other).earliestDelivery()).as("planda olmayan ürün").isNull();
    }

    @Test
    @DisplayName("Plan siparişin yalnızca bir kısmını kapsıyorsa kalanın kendi tarihi kaybolmaz")
    void aPartialPlanDoesNotHideTheOrdersOwnDate() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 0, 5);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 5));
        dueOn(order, LocalDate.now().plusDays(5));
        planLinked(order, fridge, 1, LocalDateTime.now().plusDays(22));

        assertThat(needOf(fridge).earliestDelivery()).as("4 adet hâlâ siparişin tarihinde")
                .isEqualTo(LocalDate.now().plusDays(5));

        planLinked(order, fridge, 4, LocalDateTime.now().plusDays(10));
        assertThat(needOf(fridge).earliestDelivery()).as("bütün adetler planlı")
                .isEqualTo(LocalDate.now().plusDays(10));
    }

    @Test
    @DisplayName("Plan siparişin tarihinden önceyse kısmi de olsa planın tarihi yazılır")
    void anEarlierPartialPlanWins() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 0, 5);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 5));
        dueOn(order, LocalDate.now().plusDays(9));
        planLinked(order, fridge, 1, LocalDateTime.now().plusDays(2));

        assertThat(needOf(fridge).earliestDelivery()).isEqualTo(LocalDate.now().plusDays(2));
    }

    @Test
    @DisplayName("Öbür depodan yapılan plan bu deponun eksiğine tarih vermez")
    void aPlanFromTheOtherWarehouseDatesOnlyItsOwnRow() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 0, 3);
        Stock inB = stock(fridge, warehouseB, 0, 2);
        Order order = order(ayse, OrderStatus.PAID,
                new OrderLine(fridge, 5, List.of(allocation(inA, 3), allocation(inB, 2))));
        planLinked(order, inA, 3, LocalDateTime.now().plusDays(1));

        assertThat(needOf(inA).earliestDelivery()).isEqualTo(LocalDate.now().plusDays(1));
        assertThat(needOf(inB).earliestDelivery()).as("B deposundan plan yok").isNull();
    }

    @Test
    @DisplayName("Planı olmayan siparişin tahmini teslim tarihi kullanılır")
    void anOrderBringsItsOwnDeliveryDate() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 0, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));
        dueOn(order, LocalDate.now().plusDays(1));

        assertThat(needOf(fridge).earliestDelivery()).isEqualTo(LocalDate.now().plusDays(1));
    }

    @Test
    @DisplayName("Makbuzlar en yeniden geriye, bugünkü eksik karşılanana kadar gelir")
    void receiptsStopOnceTheShortageIsCovered() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        exit(washer, 4, null);
        String middle = exit(washer, 2, null).receipt().getReceiptNo();
        String newest = exit(washer, 1, null).receipt().getReceiptNo();
        jdbc.update("UPDATE stocks SET quantity = -2 WHERE id = ?", washer.getId());

        assertThat(negativeOf(washer).receipts())
                .extracting(NegativeStockDto.Receipt::receiptNo, NegativeStockDto.Receipt::quantity)
                .as("adetler bugünkü 2 eksiği aşmaz").containsExactly(tuple(newest, 1), tuple(middle, 1));
    }

    @Test
    @DisplayName("Eksiği girişle kapanmış makbuz, sipariş tesliminin sonraki eksiğinden sorumlu tutulmaz")
    void aRefilledReceiptIsNotBlamedForALaterOrderDelivery() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        exit(washer, 3, null);
        stockService.addToStock(washer.getId(), 10);
        Order order = order(ayse, OrderStatus.PAID, share(washer, 2));
        jdbc.update("UPDATE stocks SET reserved_quantity = 2 WHERE id = ?", washer.getId());
        exit(washer, 7, null);
        deliveryService.applyDeliveredEffects(order, "admin", "ADMIN");

        NegativeStockDto negative = negativeOf(washer);
        assertThat(negative.missing()).isEqualTo(2);
        assertThat(negative.receipts()).as("eksiği sipariş teslimi doğurdu").isEmpty();
    }

    @Test
    @DisplayName("Kapanmış eksikten sonra yeni makbuz eksiye düşürürse yalnızca o makbuz gösterilir")
    void onlyExitsSinceTheRowWasLastCoveredAreBlamed() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        exit(washer, 3, null);
        stockService.addToStock(washer.getId(), 3);
        String current = exit(washer, 2, null).receipt().getReceiptNo();
        Order order = order(ayse, OrderStatus.PAID, share(washer, 2));
        deliveryService.applyDeliveredEffects(order, "admin", "ADMIN");

        NegativeStockDto negative = negativeOf(washer);
        assertThat(negative.missing()).isEqualTo(4);
        assertThat(negative.receipts())
                .extracting(NegativeStockDto.Receipt::receiptNo, NegativeStockDto.Receipt::quantity)
                .containsExactly(tuple(current, 2));
    }

    @Test
    @DisplayName("Giriş eksiği tam kapatmadıysa makbuz kalan eksikle görünmeye devam eder")
    void aPartlyRefilledShortageStillNamesItsReceipt() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        String receiptNo = exit(washer, 3, null).receipt().getReceiptNo();
        stockService.addToStock(washer.getId(), 1);
        String second = exit(washer, 1, null).receipt().getReceiptNo();
        stockService.addToStock(washer.getId(), 1);

        assertThat(negativeOf(washer).receipts())
                .extracting(NegativeStockDto.Receipt::receiptNo, NegativeStockDto.Receipt::quantity)
                .containsExactly(tuple(second, 1), tuple(receiptNo, 1));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Stoğu eksiye düşüren sipariş teslimi satırın hareketlerinde görünür")
    void theOrderDeliveryBehindAShortageIsInTheRowsMovements() throws Exception {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 2, 2);
        Stock inB = stock(fridge, warehouseB, 1, 1);
        Order order = order(ayse, OrderStatus.PAID,
                new OrderLine(fridge, 3, List.of(allocation(inA, 2), allocation(inB, 1))));
        exit(inA, 2, null);
        deliveryService.applyDeliveredEffects(order, "admin", "ADMIN");

        assertThat(negativeOf(inA).receipts()).isEmpty();
        mockMvc.perform(get("/api/admin/stock-events").param("stockId", inA.getId().toString())
                        .param("eventType", "QUANTITY_CHANGED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].stockId").value(inA.getId()))
                .andExpect(jsonPath("$.content[0].oldValue").value(0))
                .andExpect(jsonPath("$.content[0].newValue").value(-2))
                .andExpect(jsonPath("$.content[0].orderNumber").value(order.getOrderNumber()));
    }

    @Test
    @DisplayName("Malı geri gelen makbuz eksiğin nedeni gösterilmez")
    void aReturnedReceiptIsNotBlamed() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        String stillOut = exit(washer, 2, null).receipt().getReceiptNo();
        returnAll(exit(washer, 3, null).transfer().getId(), 3);

        NegativeStockDto negative = negativeOf(washer);
        assertThat(negative.missing()).isEqualTo(2);
        assertThat(negative.receipts()).extracting(NegativeStockDto.Receipt::receiptNo).containsExactly(stillOut);
    }

    @Test
    @DisplayName("Aynı makbuzun aynı satırdan çıkan kalemleri tek makbuzdur")
    void linesOfOneReceiptAreAddedUp() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        ServiceHandoverRequest request = request(washer, 1, null);
        request.setItems(List.of(line(washer, 1), line(washer, 2)));
        issue(request, washer);

        assertThat(negativeOf(washer).receipts()).singleElement()
                .satisfies(receipt -> assertThat(receipt.quantity()).isEqualTo(3));
    }

    @Test
    @DisplayName("Makbuzu bulunamayan eksi satır yine listededir")
    void aNegativeRowWithoutReceiptIsStillListed() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, -2, 0);

        assertThat(negativeOf(washer).receipts()).isEmpty();
    }

    @Test
    @DisplayName("Sahibi bulunamayan rezerve listede kalır")
    void orphanReservationIsStillListed() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 1, 4);
        order(ayse, OrderStatus.PAID, share(fridge, 1));

        SupplyNeedDto need = needOf(fridge);
        assertThat(need.missing()).isEqualTo(3);
        assertThat(need.unexplained()).isEqualTo(3);
        assertThat(need.earliestDelivery()).isNull();
    }

    @Test
    @DisplayName("Toplam gerçek sayıdır, sayfa onu kesmez; sayfalar arasında satır kaybolmaz")
    void theTotalCountsRowsBeyondThePage() {
        long needsBefore = shortages.supplyNeeds(0, 1).total();
        long negativesBefore = shortages.negativeStocks(0, 1).total();
        for (int i = 0; i < 3; i++) stock(product("Ürün " + i), warehouseA, -1, 2);

        assertThat(shortages.supplyNeeds(0, 1).total()).isEqualTo(needsBefore + 3);
        assertThat(shortages.negativeStocks(0, 1).total()).isEqualTo(negativesBefore + 3);
        assertThat(pagedIds(page -> shortages.supplyNeeds(page, 1).items().stream()
                .map(SupplyNeedDto::stockId).toList(), needsBefore + 3)).containsExactlyElementsOf(suppliedRows());
        assertThat(pagedIds(page -> shortages.negativeStocks(page, 1).items().stream()
                .map(NegativeStockDto::stockId).toList(), negativesBefore + 3)).containsExactlyElementsOf(negativeRows());
        assertThat(shortages.supplyNeeds(Integer.MAX_VALUE, EVERYTHING).items()).isEmpty();
    }

    @Test
    @DisplayName("Sorgu sayısı satır sayısıyla artmaz")
    void manyRowsAreReadWithTheSameNumberOfQueries() {
        shortRow(0);
        long needsOfOne = queriesFor(() -> shortages.supplyNeeds(0, EVERYTHING));
        long negativesOfOne = queriesFor(() -> shortages.negativeStocks(0, EVERYTHING));
        for (int i = 1; i < 4; i++) shortRow(i);

        assertThat(queriesFor(() -> shortages.supplyNeeds(0, EVERYTHING))).as("tedarik").isEqualTo(needsOfOne);
        assertThat(queriesFor(() -> shortages.negativeStocks(0, EVERYTHING))).as("eksi").isEqualTo(negativesOfOne);
    }

    @Test
    @WithMockUser(roles = "STOCK_IN")
    @DisplayName("Uçlar toplamı ve satırları JSON olarak verir; bozuk sayfa numarası hata vermez")
    void theEndpointsServeBothLists() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, -1_000_000, 5);

        mockMvc.perform(get("/api/admin/stocks/negative"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.items[0].stockId").value(washer.getId()))
                .andExpect(jsonPath("$.items[0].product.name").value("Çamaşır Makinesi"))
                .andExpect(jsonPath("$.items[0].warehouse.id").value(warehouseA.getId()))
                .andExpect(jsonPath("$.items[0].missing").value(1_000_000))
                .andExpect(jsonPath("$.items[0].receipts").isEmpty());
        mockMvc.perform(get("/api/admin/stocks/supply-needs").param("page", "-1").param("size", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    private void shortRow(int i) {
        Stock row = stock(product("Ürün " + i), warehouseA, 0, 1);
        order(ayse, OrderStatus.PAID, share(row, 1));
        exit(row, 1, LocalDateTime.now().plusDays(1));
        exit(row, 2, null);
    }

    private SupplyNeedDto needOf(Stock row) {
        return shortages.supplyNeeds(0, EVERYTHING).items().stream()
                .filter(need -> need.stockId().equals(row.getId())).findFirst()
                .orElseThrow(() -> new AssertionError("Tedarik edilecekler arasında yok: " + row));
    }

    private NegativeStockDto negativeOf(Stock row) {
        return shortages.negativeStocks(0, EVERYTHING).items().stream()
                .filter(negative -> negative.stockId().equals(row.getId())).findFirst()
                .orElseThrow(() -> new AssertionError("Eksi stokta yok: " + row));
    }

    private List<Long> suppliedRows() {
        return shortages.supplyNeeds(0, EVERYTHING).items().stream().map(SupplyNeedDto::stockId).toList();
    }

    private List<Long> negativeRows() {
        CountedList<NegativeStockDto> all = shortages.negativeStocks(0, EVERYTHING);
        return all.items().stream().map(NegativeStockDto::stockId).toList();
    }

    private static List<Long> pagedIds(IntFunction<List<Long>> page, long pages) {
        return IntStream.range(0, (int) pages).mapToObj(page).flatMap(List::stream).toList();
    }

    /** Eksiği onaylanmış makbuz; tarih verilirse ileri tarihli çıkış. */
    private ServiceHandoverService.Result exit(Stock row, int quantity, LocalDateTime scheduledAt) {
        return issue(request(row, quantity, scheduledAt), row);
    }

    private void planLinked(Order order, Stock row, int quantity, LocalDateTime day) {
        ServiceHandoverRequest request = request(row, quantity, day);
        request.setOrderId(order.getId());
        issue(request, row);
    }

    private void dueOn(Order order, LocalDate day) {
        jdbc.update("UPDATE orders SET estimated_delivery_date = ? WHERE id = ?", day, order.getId());
    }

    private ServiceHandoverService.Result issue(ServiceHandoverRequest request, Stock... rows) {
        request.setAcknowledgedShortages(Arrays.stream(rows)
                .map(row -> new AcknowledgedShortage(row.getProduct().getId(), 99)).toList());
        return handoverService.handOver(request, "admin");
    }

    private ServiceHandoverRequest request(Stock row, int quantity, LocalDateTime scheduledAt) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(row.getWarehouse().getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setScheduledDeliveryAt(scheduledAt);
        request.setItems(List.of(line(row, quantity)));
        return request;
    }

    private static ServiceHandoverRequest.Item line(Stock row, int quantity) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setProductId(row.getProduct().getId());
        line.setStockId(row.getId());
        line.setQuantity(quantity);
        return line;
    }

    private void returnAll(Long transferId, int quantity) {
        StockTransfer transfer = transferService.getTransferById(transferId).orElseThrow();
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(transfer.getItems().get(0).getId());
        line.setQuantity(quantity);
        TransferReturnRequest back = new TransferReturnRequest();
        // Aynı saat vuruşunda girilen iade, yuvarlanan çıkış saatinden önce görünebilir.
        back.setReturnedAt(LocalDateTime.now().plusSeconds(1));
        back.setReason(TransferReturnReason.UNDELIVERED);
        back.setItems(List.of(line));
        transferService.recordReturn(transferId, back);
    }

    /** Sayaç bütün uygulamayı sayar; arka plan işleri yalnızca ekleyebildiği için en azı alınır. */
    private long queriesFor(Supplier<?> read) {
        Statistics statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        return IntStream.range(0, 10).mapToLong(i -> {
            long before = statistics.getPrepareStatementCount();
            read.get();
            return statistics.getPrepareStatementCount() - before;
        }).min().orElseThrow();
    }
}
