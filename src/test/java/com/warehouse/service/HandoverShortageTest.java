package com.warehouse.service;

import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.NotificationRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.StockShortageDto;
import com.warehouse.entity.Order;
import com.warehouse.entity.Product;
import com.warehouse.entity.ProductType;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.StockTransferItem;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferType;
import com.warehouse.enums.WarehouseType;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.StockShortageException;
import com.warehouse.exception.WarehouseManagementException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stok yetmese de mal çıkıyorsa makbuz kesilebilmeli.
 *
 * <p>Sistem engellediğinde fiş elle yazılıyor ve girilene kadar stok yanlış kalıyordu. Eksiye
 * düşmek ise yalnızca eksiği gören kullanıcının onayıyla olmalı: aynı kapı sıradan transfere,
 * satışa ya da emanet mala açılırsa olmayan mal satılır.</p>
 */
class HandoverShortageTest extends OrderReservationFixture {

    private static final String SHORTAGE_TITLE = "Stok Eksiye Düştü";

    @Autowired private MockMvc mockMvc;
    @Autowired private StockService stockService;
    @Autowired private CartService cartService;
    @Autowired private CheckoutService checkoutService;

    /** Üst sınıfın silmesinden önce çalışır; sepet müşteriye ve ürüne bağlıdır. */
    @AfterEach
    void removeCarts() {
        jdbc.update("DELETE FROM cart_items WHERE cart_id IN (SELECT id FROM carts WHERE customer_id = ?)", ayse.getId());
        jdbc.update("DELETE FROM carts WHERE customer_id = ?", ayse.getId());
    }

    // ─── Yeni makbuz ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("Onay yoksa 409 döner; stok, makbuz ve bildirim oluşmaz")
    void withoutApprovalNothingIsWritten() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 1, 0);

        mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON)
                        .content(handoverJson(washer.getProduct(), 3, "")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("STOCK_006"))
                .andExpect(jsonPath("$.message").value("Stok yetmiyor. Yine de çıkış yapılsın mı?"))
                .andExpect(jsonPath("$.shortages.length()").value(1))
                .andExpect(jsonPath("$.shortages[0].productId").value(washer.getProduct().getId()))
                .andExpect(jsonPath("$.shortages[0].available").value(1))
                .andExpect(jsonPath("$.shortages[0].requested").value(3))
                .andExpect(jsonPath("$.shortages[0].shortage").value(2));

        assertStock(washer, 1, 0);
        assertThat(transfersInWarehouseA()).isZero();
        assertThat(shortageNotices()).isEmpty();
    }

    @Test
    @DisplayName("Stok çıkış rolünün onayıyla stok 0'dan −3'e düşer, kalem eksiği saklar")
    void approvedExitGoesNegative() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);

        mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON)
                        .content(handoverJson(washer.getProduct(), 3, """
                                , "acknowledgedShortages": [{"productId": %d, "quantity": 3}]
                                """.formatted(washer.getProduct().getId()))))
                .andExpect(status().is2xxSuccessful());

        assertStock(washer, -3, 0);
        assertThat(shortageOf(washer)).isEqualTo(3);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"null", "{\"quantity\": 3}", "{\"productId\": 1}", "{\"productId\": 1, \"quantity\": 0}"})
    @DisplayName("Eksik yazılmış onay sunucu hatası değil 400 verir")
    void aMalformedApprovalIsABadRequest(String approval) throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);

        mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON)
                        .content(handoverJson(washer.getProduct(), 3, ", \"acknowledgedShortages\": [" + approval + "]")))
                .andExpect(status().isBadRequest());

        assertStock(washer, 0, 0);
    }

    @Test
    @DisplayName("Yalnızca sıfırın altına inen adet eksik sayılır")
    void onlyTheUnitsBelowZeroAreStored() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 1, 0);

        exit(washer, 3, 2);

        assertStock(washer, -2, 0);
        assertThat(shortageOf(washer)).isEqualTo(2);
    }

    @Test
    @DisplayName("Başkasına ayrılmış mal onayla çıkar; stok eksiye düşmediği için kalem eksik taşımaz")
    void unitsReservedForAnotherOrderLeaveWithApproval() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 2);
        order(mehmet, OrderStatus.PAID, share(washer, 2));

        asksFor(() -> exit(washer, 2), washer, 2);
        exit(washer, 2, 2);

        assertStock(washer, 0, 2);
        assertThat(shortageOf(washer)).isZero();
        assertThat(shortageNotices()).isEmpty();
    }

    @Test
    @DisplayName("Siparişe ayrılmış malı o siparişe bağlı makbuz sormadan çıkarır")
    void theLinkedOrdersOwnUnitsAreNotAShortage() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 1, 1);
        Order order = order(ayse, OrderStatus.PAID, share(washer, 1));

        handOver(order, null, warehouseA, washer.getProduct(), 1);

        assertStock(washer, 0, 0);
    }

    @Test
    @DisplayName("Stok siparişin payından azsa da raftaki mal o siparişe sorulmadan gider")
    void theRestOfTheLinkedOrdersShareCountsAsAvailable() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 3);
        Order order = order(ayse, OrderStatus.PAID, share(washer, 3));

        handOver(order, null, warehouseA, washer.getProduct(), 2);

        assertStock(washer, 0, 1);
    }

    @Test
    @DisplayName("Onaylı ileri tarihli çıkış stoğu düşürmez, olmayan malı da rezerve eder")
    void plannedExitReservesBeyondStock() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);

        asksFor(() -> plan(washer, 3), washer, 3);
        plan(washer, 3, 3);

        assertStock(washer, 0, 3);
        assertThat(shortageOf(washer)).isZero();
        assertThat(shortageNotices()).as("stok henüz eksiye düşmedi").isEmpty();
    }

    @Test
    @DisplayName("Gerçek eksik onaylanandan büyükse yeniden sorulur")
    void largerShortageThanApprovedAsksAgain() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);

        asksFor(() -> exit(washer, 3, 2), washer, 3);
        assertStock(washer, 0, 0);

        Stock another = stock(product("Fırın"), warehouseA, 9, 0);
        asksFor(() -> issue(request(warehouseA, line(washer, 3)), approval(another, 3)), washer, 3);
        assertStock(washer, 0, 0);
    }

    @Test
    @DisplayName("Aynı ürünün iki satırı birlikte hesaplanır")
    void twoLinesOfOneProductAreJudgedTogether() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 3, 0);
        ServiceHandoverRequest.Item byProduct = line(washer, 2);
        byProduct.setStockId(null);
        ServiceHandoverRequest now = request(warehouseA, line(washer, 2), byProduct);
        ServiceHandoverRequest later = request(warehouseA, line(washer, 2), byProduct);
        later.setScheduledDeliveryAt(LocalDateTime.now().plusDays(3));

        asksFor(() -> issue(now), washer, 1);
        asksFor(() -> issue(later), washer, 1);
        isRefused(() -> transferService.createTransfer(transfer(washer, 2, 2)), ErrorCode.INSUFFICIENT_STOCK);

        issue(now, approval(washer, 1));
        assertStock(washer, -1, 0);
        assertThat(jdbc.queryForObject("SELECT SUM(shortage_quantity) FROM stock_transfer_items WHERE product_id = ?",
                Integer.class, washer.getProduct().getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("Depoda kaydı olmayan ürünün satırı makbuzla birlikte açılır; makbuz kesilmezse açılmaz")
    void productWithoutAStockRowGetsOneOnSave() {
        Product washer = product("Çamaşır Makinesi");

        assertThatThrownBy(() -> handOver(null, null, warehouseA, washer, 2))
                .isInstanceOfSatisfying(StockShortageException.class, e ->
                        assertThat(e.getShortages()).extracting(StockShortageDto::shortage).containsExactly(2));
        assertThat(quantitiesOf(washer)).as("reddedilen makbuz satır bırakmaz").isEmpty();

        ServiceHandoverRequest request = request(warehouseA, line(washer, 2));
        issue(request, new AcknowledgedShortage(washer.getId(), 2));

        assertThat(quantitiesOf(washer)).containsExactly(-2);
    }

    @Test
    @DisplayName("Aynı anda kesilen iki makbuz ürünün tek satırını açar")
    void simultaneousReceiptsOpenOneRow() throws Exception {
        assumeTrue(hasUniqueRowIndex(), "Kısmi benzersiz indeks yalnızca Flyway kurulu PostgreSQL'de var");
        Product washer = product("Çamaşır Makinesi");
        Product oven = product("Fırın");

        together(
                () -> issue(request(warehouseA, line(washer, 2), line(oven, 1)),
                        new AcknowledgedShortage(washer.getId(), 9), new AcknowledgedShortage(oven.getId(), 9)),
                () -> issue(request(warehouseA, line(oven, 1), line(washer, 3)),
                        new AcknowledgedShortage(washer.getId(), 9), new AcknowledgedShortage(oven.getId(), 9)));

        assertThat(quantitiesOf(washer)).containsExactly(-5);
        assertThat(quantitiesOf(oven)).containsExactly(-2);
    }

    @Test
    @DisplayName("Aynı anda çıkan iki makbuzdan ikincisi, birincinin bıraktığı stoğa göre sorulur")
    void approvalIsJudgedOnTheLockedStock() throws Exception {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 3, 0);
        Callable<Integer> exit = () -> {
            try {
                exit(washer, 3);
                return 0;
            } catch (StockShortageException e) {
                return e.getShortages().get(0).shortage();
            }
        };

        assertThat(together(exit, exit)).as("sorulan eksikler").containsExactlyInAnyOrder(0, 3);
        assertStock(washer, 0, 0);
    }

    @Test
    @DisplayName("Başka ürünün stok satırı gösterilerek o ürünün malı düşürülemez")
    void aRowOfAnotherProductIsRefused() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);
        ServiceHandoverRequest.Item mixed = line(product("Fırın"), 1);
        mixed.setStockId(washer.getId());

        isRefused(() -> issue(request(warehouseA, mixed)), ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);

        assertStock(washer, 5, 0);
    }

    @ParameterizedTest(name = "siparişe bağlı: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("Setin kendi stoğu yoktur: makbuz üyelerini ister, sete satır açılmaz")
    void aSetIsRefusedInsteadOfGoingNegative(boolean linked) {
        Product set = set("Ankastre Set");
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 1);
        ServiceHandoverRequest request = request(warehouseA, line(washer, 1), line(set, 1));
        if (linked) request.setOrderId(order(ayse, OrderStatus.PAID, share(washer, 1)).getId());

        asksForSetMembers(() -> issue(request, new AcknowledgedShortage(set.getId(), 1)), "Ankastre Set");

        assertThat(quantitiesOf(set)).as("setin stok satırları").isEmpty();
        assertStock(washer, 5, 1);
        assertThat(transfersInWarehouseA()).isZero();
    }

    @Test
    @DisplayName("Düzeltmeyle de makbuza set yazılamaz")
    void aReceiptCannotBeEditedIntoASet() {
        Product set = set("Ankastre Set");
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);
        Long receipt = exit(washer, 1);

        asksForSetMembers(() -> edit(receipt, warehouseA, List.of(line(set, 1)),
                new AcknowledgedShortage(set.getId(), 1)), "Ankastre Set");

        assertThat(quantitiesOf(set)).as("setin stok satırları").isEmpty();
        assertStock(washer, 4, 0);
    }

    // ─── Planı kapatma ───────────────────────────────────────────────────────

    @Test
    @DisplayName("Malı gelmemiş planlı teslimat kapatılırken yeniden sorulur")
    void closingAPlanAsksWhenTheGoodsNeverArrived() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        Long planned = plan(washer, 3, 3);

        asksFor(() -> close(planned), washer, 3);
        assertStock(washer, 0, 3);
        assertThat(transferService.getTransferByIdOrThrow(planned).getStatus()).isEqualTo(TransferStatus.IN_TRANSIT);

        close(planned, approval(washer, 3));

        assertStock(washer, -3, 0);
        assertThat(shortageOf(washer)).isEqualTo(3);
    }

    @Test
    @DisplayName("Malı gelmiş planlı teslimat sormadan kapanır")
    void closingAPlanWhoseGoodsArrivedDoesNotAsk() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        Long planned = plan(washer, 3, 3);
        stockService.addToStock(washer.getId(), 3);

        close(planned);

        assertStock(washer, 0, 0);
        assertThat(shortageOf(washer)).isZero();
    }

    @Test
    @DisplayName("Raftaki mal siparişe ayrılmışken kapatılan teslimat sorar: giden, siparişin malıdır")
    void closingAPlanDoesNotTakeAnotherOrdersUnitsSilently() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 2);
        order(mehmet, OrderStatus.PAID, share(washer, 2));
        Long planned = plan(washer, 2, 2);
        assertStock(washer, 2, 4);

        asksFor(() -> close(planned), washer, 2);
        close(planned, approval(washer, 2));

        assertStock(washer, 0, 2);
        assertThat(shortageOf(washer)).isZero();
    }

    @Test
    @DisplayName("Siparişe bağlı planın hem siparişten gelen hem kendi adedi kullanılabilir sayılır")
    void closingALinkedPlanCountsBothOfItsReservations() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 3, 2);
        Order order = order(ayse, OrderStatus.PAID, share(washer, 2));
        Long planned = plan(order, warehouseA, washer.getProduct(), 1, 2).transfer().getId();
        assertStock(washer, 3, 3);

        close(planned);

        assertStock(washer, 0, 0);
    }

    @Test
    @DisplayName("Onay taşımayan tamamlama yolu planı eksiye düşürerek kapatamaz")
    void thePlainCompletionCannotCloseAShortPlan() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        Long planned = plan(washer, 3, 3);

        isRefused(() -> transferService.completeTransfer(planned, null), ErrorCode.INSUFFICIENT_STOCK);

        assertStock(washer, 0, 3);
    }

    // ─── Düzeltme ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Makbuz artırılınca yalnızca eklenen adet sorulur, onaylanınca eksik yeniden yazılır")
    void editingAReceiptUsesTheSameApproval() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 0);
        Long receipt = exit(washer, 2);

        asksFor(() -> edit(receipt, warehouseA, List.of(line(washer, 5))), washer, 3);
        assertStock(washer, 0, 0);

        edit(receipt, warehouseA, List.of(line(washer, 5)), approval(washer, 3));
        assertStock(washer, -3, 0);
        assertThat(shortageOf(washer)).isEqualTo(3);

        edit(receipt, warehouseA, List.of(line(washer, 3)));
        assertStock(washer, -1, 0);
        assertThat(shortageOf(washer)).as("azaltmak sormaz ama eksiği yeniden yazar").isEqualTo(1);
    }

    @Test
    @DisplayName("Eksideki ürünün satırı değişmeden başka ürün eklenince eksik için yeniden sorulmaz")
    void anUnchangedLineIsNotAskedAgain() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        Stock oven = stock(product("Fırın"), warehouseA, 5, 0);
        Long receipt = exit(washer, 3, 3);

        edit(receipt, warehouseA, List.of(line(washer, 3), line(oven, 1)));

        assertStock(washer, -3, 0);
        assertStock(oven, 4, 0);
        assertThat(shortageOf(washer)).isEqualTo(3);
    }

    @Test
    @DisplayName("Makbuz ürünün hiç bulunmadığı depoya alınınca satır orada açılır")
    void movingAReceiptToAWarehouseWithoutTheProductOpensARow() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 0);
        Long receipt = exit(washer, 2);
        ServiceHandoverRequest.Item moved = line(washer.getProduct(), 2);

        asksForUnits(() -> edit(receipt, warehouseB, List.of(moved)), 2);
        assertThat(quantitiesOf(washer.getProduct())).containsExactly(0);

        edit(receipt, warehouseB, List.of(moved), approval(washer, 2));

        assertThat(quantitiesOf(washer.getProduct())).as("A deposuna geri geldi, B'den çıktı")
                .containsExactlyInAnyOrder(2, -2);
    }

    @Test
    @DisplayName("Planlı çıkış düzeltilirken olmayan mal onayla rezerve edilir")
    void editingAPlanReservesWithApproval() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 0);
        Long planned = plan(washer, 2);

        asksFor(() -> edit(planned, warehouseA, List.of(line(washer, 4))), washer, 2);
        edit(planned, warehouseA, List.of(line(washer, 4)), approval(washer, 2));

        assertStock(washer, 2, 4);
        assertThat(shortageOf(washer)).isZero();
    }

    @Test
    @DisplayName("Satırı silinmiş planın düzeltilmesi, yeni satırdaki başkasının rezervesini açmaz")
    void editingAPlanWhoseRowWasDeletedKeepsTheNewRowsReservations() {
        Stock deleted = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);
        Long planned = plan(deleted, 2);
        deleteRow(deleted);
        Stock reopened = stock(deleted.getProduct(), warehouseA, 9, 4);

        edit(planned, warehouseA, List.of(line(reopened, 3)));

        assertStock(reopened, 9, 7);
    }

    // ─── Emanet depo ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("Emanet mal onayla bile eksiye düşmez: yeni makbuz, plan, düzeltme ve kapatma")
    void consignmentWarehouseNeverGoesNegative() {
        makeConsignment(warehouseA);
        Stock consigned = consigned(product("Çamaşır Makinesi"), "Ayşe Yılmaz", 2);
        AcknowledgedShortage approval = approval(consigned, 99);

        isRefused(() -> exit(consigned, 3, 99), ErrorCode.INSUFFICIENT_STOCK);
        isRefused(() -> plan(consigned, 3, 99), ErrorCode.INSUFFICIENT_STOCK);
        assertStock(consigned, 2, 0);

        Long receipt = exit(consigned, 1);
        isRefused(() -> edit(receipt, warehouseA, List.of(line(consigned, 3)), approval), ErrorCode.INSUFFICIENT_STOCK);
        assertStock(consigned, 1, 0);

        Long planned = plan(consigned, 1);
        jdbc.update("UPDATE stocks SET quantity = 0 WHERE id = ?", consigned.getId());
        isRefused(() -> close(planned, approval), ErrorCode.INSUFFICIENT_STOCK);
        assertStock(consigned, 0, 1);
    }

    @Test
    @DisplayName("Emanet depoda kaydı olmayan ürün için satır açılmaz")
    void noRowIsOpenedInAConsignmentWarehouse() {
        makeConsignment(warehouseA);
        Product washer = product("Çamaşır Makinesi");

        isRefused(() -> issue(request(warehouseA, line(washer, 1)), new AcknowledgedShortage(washer.getId(), 1)),
                ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);

        assertThat(quantitiesOf(washer)).isEmpty();
    }

    @Test
    @DisplayName("Yoldaki emanet transferi de eksiye düşerek tamamlanamaz")
    void aConsignmentTransferOnTheRoadCannotGoNegative() {
        makeConsignment(warehouseA);
        Stock consigned = consigned(product("Çamaşır Makinesi"), "Ayşe Yılmaz", 2);
        Long started = transferService.startTransfer(
                transferService.createTransfer(transfer(consigned, 2)).getId()).getId();
        jdbc.update("UPDATE stocks SET quantity = 1 WHERE id = ?", consigned.getId());

        isRefused(() -> transferService.completeTransfer(started, null), ErrorCode.INSUFFICIENT_STOCK);

        assertStock(consigned, 1, 2);
    }

    @Test
    @DisplayName("Emanet satırı silinen bekleyen transfer, başka müşterinin malıyla başlatılamaz")
    void aPendingTransferDoesNotFallBackToAnotherCustomersRow() {
        makeConsignment(warehouseA);
        Product washer = product("Çamaşır Makinesi");
        Stock ofAyse = consigned(washer, "Ayşe Yılmaz", 2);
        Long withRow = transferService.createTransfer(transfer(ofAyse, 1)).getId();
        // Satır numarası gönderilmeden açılan transfer de hangi müşterinin malı olduğunu bilmelidir.
        StockTransfer noRowGiven = transfer(ofAyse, 1);
        noRowGiven.getItems().get(0).setStockId(null);
        Long withoutRow = transferService.createTransfer(noRowGiven).getId();
        Stock ofMehmet = consigned(washer, "Mehmet Kaya", 5);
        deleteRow(ofAyse);

        for (Long pending : List.of(withRow, withoutRow)) {
            isRefused(() -> transferService.startTransfer(pending), ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);
            isRefused(() -> transferService.completeTransfer(pending, null), ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);
        }

        assertStock(ofMehmet, 5, 0);
    }

    @Test
    @DisplayName("Satır numarası gönderilmeden açılan emanet transferi kendi satırından çıkar")
    void aConsignmentTransferWithoutARowNumberKeepsItsRow() {
        makeConsignment(warehouseA);
        Stock ofAyse = consigned(product("Çamaşır Makinesi"), "Ayşe Yılmaz", 2);
        StockTransfer noRowGiven = transfer(ofAyse, 1);
        noRowGiven.getItems().get(0).setStockId(null);

        Long pending = transferService.createTransfer(noRowGiven).getId();
        transferService.startTransfer(pending);

        assertStock(ofAyse, 2, 1);
    }

    @Test
    @DisplayName("Emanet depoda ürünün iki sahibi varken satırı seçilmemiş çıkış rastgele birinin malını almaz")
    void anExitMustNameTheOwnerWhenConsignedGoodsHaveSeveral() {
        makeConsignment(warehouseA);
        Product washer = product("Çamaşır Makinesi");
        Stock ofAyse = consigned(washer, "Ayşe Yılmaz", 2);
        Stock ofMehmet = consigned(washer, "Mehmet Kaya", 5);

        isRefused(() -> issue(request(warehouseA, line(washer, 1))), ErrorCode.VALIDATION_ERROR);
        isRefused(() -> transferService.createTransfer(transfer(washer, 1)), ErrorCode.VALIDATION_ERROR);

        assertStock(ofAyse, 2, 0);
        assertStock(ofMehmet, 5, 0);
    }

    @Test
    @DisplayName("Emanet satırı silinen makbuzun düzeltilmesi, malı başka müşterinin satırına yazmaz")
    void editingAReceiptDoesNotReturnGoodsToAnotherCustomersRow() {
        makeConsignment(warehouseA);
        Product washer = product("Çamaşır Makinesi");
        Stock ofAyse = consigned(washer, "Ayşe Yılmaz", 2);
        Long receipt = exit(ofAyse, 2);
        Stock ofMehmet = consigned(washer, "Mehmet Kaya", 5);
        deleteRow(ofAyse);

        isRefused(() -> edit(receipt, warehouseA, List.of(line(ofMehmet, 1))), ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);

        assertStock(ofMehmet, 5, 0);
    }

    // ─── Eksiye düşemeyen yollar ─────────────────────────────────────────────

    @Test
    @DisplayName("Bekleyen sıradan transfer yetersiz stokla ne başlatılır ne tamamlanır")
    void ordinaryPendingTransferStillNeedsStock() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 3, 0);
        Long pending = transferService.createTransfer(transfer(washer, 3)).getId();
        stockService.removeFromStock(washer.getId(), 1);

        isRefused(() -> transferService.completeTransfer(pending, null), ErrorCode.INSUFFICIENT_STOCK);
        isRefused(() -> transferService.startTransfer(pending), ErrorCode.INSUFFICIENT_STOCK);

        assertStock(washer, 2, 0);
    }

    @Test
    @DisplayName("Stok çıkarma, site satışı ve yeni transfer olmayan malı çıkaramaz")
    void removalSaleAndNewTransferStillNeedStock() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 1, 0);
        Product washerProduct = washer.getProduct();

        assertThatThrownBy(() -> stockService.removeFromStock(washer.getId(), 2)).isInstanceOf(RuntimeException.class);
        isRefused(() -> transferService.createTransfer(transfer(washer, 2)), ErrorCode.INSUFFICIENT_STOCK);
        isRefused(() -> transferService.createTransfer(transfer(product("Fırın"), 1)), ErrorCode.PRODUCT_NOT_IN_WAREHOUSE);
        cartService.addItem(ayse.getId(), null, washerProduct.getId(), 1);
        exit(washer, 2, 1);
        assertThat(checkoutService.validateCheckout(ayse.getId()).getErrors()).as("eksideki ürün satılamaz")
                .isNotEmpty();

        assertStock(washer, -1, 0);
    }

    @Test
    @DisplayName("Yoldaki transfer sormadan tamamlanır: rezervesi alınmıştı ve mal gitti")
    void aTransferOnTheRoadMayGoNegative() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 2, 0);
        Long started = transferService.startTransfer(
                transferService.createTransfer(transfer(washer, 2)).getId()).getId();
        jdbc.update("UPDATE stocks SET quantity = 1 WHERE id = ?", washer.getId());

        transferService.completeTransfer(started, null);

        assertStock(washer, -1, 0);
        assertThat(shortageOf(washer)).isEqualTo(1);
        assertThat(shortageNotices()).singleElement().asString().contains("Çamaşır Makinesi: 1 adet");
    }

    // ─── Sipariş teslimi ─────────────────────────────────────────────────────

    @Test
    @DisplayName("Sipariş teslimi eksiği silmez: −3 iken 2 adet teslim −5 yapar")
    void orderDeliveryKeepsTheTrueNegative() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, -3, 2);

        allocationService.deliverRemaining(order(ayse, OrderStatus.SHIPPED, share(washer, 2)));

        assertStock(washer, -5, 0);
    }

    @Test
    @DisplayName("Payı kayıtlı olmayan eski siparişin teslimi eksiği ne siler ne büyütür")
    void oldOrderDeliveryNeitherErasesNorDeepens() {
        Stock negative = stock(product("Çamaşır Makinesi"), warehouseA, -3, 2);
        Stock low = stock(product("Fırın"), warehouseA, 1, 2);
        Stock enough = stock(product("Ocak"), warehouseA, 5, 2);

        for (Stock row : List.of(negative, low, enough)) {
            allocationService.deliverRemaining(oldOrder(ayse, OrderStatus.SHIPPED, row, 2));
        }

        assertStock(negative, -3, 0);
        assertStock(low, 0, 0);
        assertStock(enough, 3, 0);
    }

    @Test
    @DisplayName("Emanet depodan ayrılmış siparişin teslimi de satırı eksiye düşürmez")
    void orderDeliveryNeverPushesConsignedGoodsBelowZero() {
        makeConsignment(warehouseA);
        Stock consigned = consigned(product("Çamaşır Makinesi"), "Ayşe Yılmaz", 1);
        jdbc.update("UPDATE stocks SET reserved_quantity = 2 WHERE id = ?", consigned.getId());

        allocationService.deliverRemaining(order(mehmet, OrderStatus.SHIPPED, share(consigned, 2)));

        assertStock(consigned, 0, 0);
    }

    // ─── Geri alma ve bildirim ───────────────────────────────────────────────

    @Test
    @DisplayName("Eksiye düşüren makbuz silinince adet geri gelir")
    void deletingTheReceiptGivesTheUnitsBack() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        Long receipt = exit(washer, 3, 3);

        transferService.deleteTransfer(receipt, "kod");

        assertStock(washer, 0, 0);
    }

    @Test
    @DisplayName("Eksiye düşen her çıkışta yöneticiye ürün, adet ve makbuz no ile bir bildirim gider")
    void theAdminIsToldAboutTheShortage() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 1, 0);
        Stock oven = stock(product("Fırın"), warehouseA, 0, 0);
        Stock kettle = stock(product("Kettle"), warehouseA, 9, 0);

        var result = issue(request(warehouseA, line(washer, 3), line(oven, 1), line(kettle, 1)),
                approval(washer, 2), approval(oven, 1));
        assertThat(shortageNotices()).singleElement().asString()
                .contains(result.receipt().getReceiptNo(), "Çamaşır Makinesi: 2 adet", "Fırın: 1 adet")
                .doesNotContain("Kettle");

        clearInvocations(notificationService);
        Long id = result.transfer().getId();
        edit(id, warehouseA, List.of(line(washer, 2), line(oven, 1), line(kettle, 1)));
        assertThat(shortageNotices()).as("eksiği azaltan düzeltme").isEmpty();

        edit(id, warehouseA, List.of(line(washer, 4), line(oven, 1), line(kettle, 1)), approval(washer, 2));
        assertThat(shortageNotices()).as("eksiği büyüten düzeltme").singleElement().asString()
                .contains(result.receipt().getReceiptNo(), "Çamaşır Makinesi: 3 adet");

        clearInvocations(notificationService);
        exit(kettle, 1);
        assertThat(shortageNotices()).as("stoğu yeten çıkış").isEmpty();
    }

    @Test
    @DisplayName("Kapatılan plan stoğu eksiye düşürünce de makbuz numarasıyla bildirilir")
    void theAdminIsToldWhenAPlanGoesBelowZero() {
        Stock washer = stock(product("Çamaşır Makinesi"), warehouseA, 0, 0);
        ServiceHandoverRequest request = request(warehouseA, line(washer, 3));
        request.setScheduledDeliveryAt(LocalDateTime.now().plusDays(3));
        var planned = issue(request, approval(washer, 3));

        close(planned.transfer().getId(), approval(washer, 3));

        assertThat(shortageNotices()).singleElement().asString()
                .contains(planned.receipt().getReceiptNo(), "Çamaşır Makinesi: 3 adet");
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    private Long exit(Stock row, int quantity, int... approved) {
        return issue(request(row.getWarehouse(), line(row, quantity)), approvals(row, approved)).transfer().getId();
    }

    private Long plan(Stock row, int quantity, int... approved) {
        ServiceHandoverRequest request = request(row.getWarehouse(), line(row, quantity));
        request.setScheduledDeliveryAt(LocalDateTime.now().plusDays(3));
        return issue(request, approvals(row, approved)).transfer().getId();
    }

    private ServiceHandoverService.Result issue(ServiceHandoverRequest request, AcknowledgedShortage... approved) {
        request.setAcknowledgedShortages(List.of(approved));
        return handoverService.handOver(request, "admin");
    }

    private void close(Long transferId, AcknowledgedShortage... approved) {
        handoverService.completeScheduledDelivery(transferId, null, "Ayşe Yılmaz", null, null,
                List.of(approved), "admin");
    }

    private void edit(Long transferId, Warehouse source, List<ServiceHandoverRequest.Item> lines,
                      AcknowledgedShortage... approved) {
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(source.getId());
        request.setItems(lines);
        request.setReason("eksik yazılmış");
        request.setAcknowledgedShortages(List.of(approved));
        handoverService.editContents(transferId, request, "admin");
    }

    private static ServiceHandoverRequest request(Warehouse from, ServiceHandoverRequest.Item... lines) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(from.getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setItems(List.of(lines));
        return request;
    }

    private static ServiceHandoverRequest.Item line(Stock row, int quantity) {
        ServiceHandoverRequest.Item line = line(row.getProduct(), quantity);
        line.setStockId(row.getId());
        return line;
    }

    private static ServiceHandoverRequest.Item line(Product product, int quantity) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setProductId(product.getId());
        line.setQuantity(quantity);
        return line;
    }

    private static AcknowledgedShortage approval(Stock row, int quantity) {
        return new AcknowledgedShortage(row.getProduct().getId(), quantity);
    }

    private static AcknowledgedShortage[] approvals(Stock row, int... quantities) {
        AcknowledgedShortage[] approved = new AcknowledgedShortage[quantities.length];
        for (int i = 0; i < quantities.length; i++) approved[i] = approval(row, quantities[i]);
        return approved;
    }

    private String handoverJson(Product product, int quantity, String extra) {
        return """
                {"sourceWarehouseId": %d, "customerFullName": "Fatma Demir", "customerPhone": "05001234567",
                 "customerAddress": "Niğde", "items": [{"productId": %d, "quantity": %d}]%s}
                """.formatted(warehouseA.getId(), product.getId(), quantity, extra);
    }

    /** Taşıyıcısı belli, transfer ekranından açılan sıradan müşteri sevkiyatı. */
    private static StockTransfer transfer(Stock row, int... quantities) {
        StockTransfer transfer = transfer(row.getProduct(), quantities);
        transfer.setSourceWarehouse(row.getWarehouse());
        transfer.getItems().forEach(item -> item.setStockId(row.getId()));
        return transfer;
    }

    private StockTransfer transfer(Product product, int quantity) {
        StockTransfer transfer = transfer(product, new int[] {quantity});
        transfer.setSourceWarehouse(warehouseA);
        return transfer;
    }

    private static StockTransfer transfer(Product product, int[] quantities) {
        StockTransfer transfer = new StockTransfer();
        transfer.setTransferType(TransferType.CUSTOMER_DELIVERY);
        transfer.setCustomerFullName("Fatma Demir");
        transfer.setCustomerPhone("05001234567");
        transfer.setCustomerAddress("Kale Mah. Niğde");
        transfer.setDriverName("Ahmet Yılmaz");
        transfer.setDriverTcId("12345678901");
        transfer.setDriverPhone("05551234567");
        transfer.setVehiclePlate("51 ATS 303");
        transfer.setTransferDate(LocalDateTime.now());
        for (int quantity : quantities) {
            StockTransferItem item = new StockTransferItem();
            item.setProduct(product);
            item.setQuantity(quantity);
            transfer.addItem(item);
        }
        return transfer;
    }

    /** Üyelerden oluşan, kendi stoğu olmayan ürün. */
    private Product set(String name) {
        Product set = product(name);
        jdbc.update("UPDATE products SET product_type = ? WHERE id = ?", ProductType.BUNDLE.name(), set.getId());
        return set;
    }

    private static void asksForSetMembers(ThrowingCallable action, String setName) {
        isRefused(action, ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(action).hasMessageContaining(setName).hasMessageContaining("setin içindeki ürünleri");
    }

    private void makeConsignment(Warehouse warehouse) {
        jdbc.update("UPDATE warehouses SET warehouse_type = ? WHERE id = ?",
                WarehouseType.EMANET_DEPO.name(), warehouse.getId());
    }

    private Stock consigned(Product product, String owner, int quantity) {
        Stock row = stock(product, warehouseA, quantity, 0);
        jdbc.update("UPDATE stocks SET customer_name = ? WHERE id = ?", owner, row.getId());
        return row;
    }

    /** Yabancı anahtar üretimde kalemin satır numarasını boşaltır. */
    private void deleteRow(Stock row) {
        jdbc.update("UPDATE stock_transfer_items SET stock_id = NULL WHERE stock_id = ?", row.getId());
        jdbc.update("DELETE FROM stocks WHERE id = ?", row.getId());
    }

    private boolean hasUniqueRowIndex() {
        String database = jdbc.execute((ConnectionCallback<String>)
                connection -> connection.getMetaData().getDatabaseProductName());
        return "PostgreSQL".equals(database) && jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE indexname = 'uk_stocks_standart_unique'", Integer.class) == 1;
    }

    @SafeVarargs
    private static <T> List<T> together(Callable<T>... jobs) throws Exception {
        SecurityContext admin = SecurityContextHolder.getContext();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(jobs.length);
        try {
            List<Future<T>> running = new ArrayList<>();
            for (Callable<T> job : jobs) {
                running.add(pool.submit(() -> {
                    SecurityContextHolder.setContext(admin);
                    start.await();
                    return job.call();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> job : running) results.add(job.get(30, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    private static void asksFor(ThrowingCallable action, Stock row, int shortage) {
        assertThatThrownBy(action).isInstanceOfSatisfying(StockShortageException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STOCK_SHORTAGE_CONFIRMATION_REQUIRED);
            assertThat(e.getShortages()).extracting(StockShortageDto::productId, StockShortageDto::shortage)
                    .as("sorulan ürün ve eksik")
                    .containsExactly(tuple(row.getProduct().getId(), shortage));
        });
    }

    private static void asksForUnits(ThrowingCallable action, int shortage) {
        assertThatThrownBy(action).isInstanceOfSatisfying(StockShortageException.class, e ->
                assertThat(e.getShortages()).extracting(StockShortageDto::shortage).containsExactly(shortage));
    }

    private static void isRefused(ThrowingCallable action, ErrorCode expected) {
        assertThatThrownBy(action).isInstanceOfSatisfying(WarehouseManagementException.class, e ->
                assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private void assertStock(Stock row, int quantity, int reserved) {
        assertThat(stockRepository.findById(row.getId()).orElseThrow())
                .as("stok satırı %s: adet, rezerve", row.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private List<Integer> quantitiesOf(Product product) {
        return jdbc.queryForList("SELECT quantity FROM stocks WHERE product_id = ?", Integer.class, product.getId());
    }

    private int shortageOf(Stock row) {
        return jdbc.queryForObject("SELECT shortage_quantity FROM stock_transfer_items WHERE product_id = ?",
                Integer.class, row.getProduct().getId());
    }

    private int transfersInWarehouseA() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM stock_transfers WHERE source_warehouse_id = ?",
                Integer.class, warehouseA.getId());
    }

    /** Eksi stok bildirimlerinin metinleri. */
    private List<String> shortageNotices() {
        ArgumentCaptor<NotificationRequest> sent = ArgumentCaptor.forClass(NotificationRequest.class);
        verify(notificationService, atLeast(0)).create(sent.capture());
        return sent.getAllValues().stream()
                .filter(notice -> SHORTAGE_TITLE.equals(notice.getTitle()))
                .map(NotificationRequest::getMessage).toList();
    }
}
