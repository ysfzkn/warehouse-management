package com.warehouse.service;

import com.warehouse.constants.BusinessMessages;
import com.warehouse.controller.AdminOrderController;
import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.OrderLinkSuggestionDto;
import com.warehouse.dto.OrderLinkSuggestionRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.dto.admin.OrderStatusUpdateRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.enums.SlipStockDecision;
import com.warehouse.enums.TransferReturnOrderOutcome;
import com.warehouse.enums.TransferReturnReason;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.service.cargo.CargoApiService;
import com.warehouse.service.notification.NotificationDispatchService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static com.warehouse.enums.SlipStockDecision.DEDUCT;
import static com.warehouse.enums.SlipStockDecision.RECORD_ONLY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Elle yazılan fiş sisteme girilene kadar mal iki yoldan daha düşebiliyor: depocu stoğu elle
 * düzeltiyor ya da sipariş panelden teslim ediliyor. Fiş girilince aynı mal ikinci kez düşüyordu.
 */
class PaperSlipStockDecisionTest extends OrderReservationFixture {

    private static final LocalDateTime SLIP_DATE = LocalDateTime.now().minusDays(9).withNano(0);
    private static final DateTimeFormatter JSON_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @Autowired private MockMvc mockMvc;
    @Autowired private StockService stockService;
    @Autowired private AdminOrderController adminOrders;
    @Autowired private TransactionTemplate transactions;
    @Autowired private OrderLinkSuggestionService orderSuggestions;

    @MockBean private NotificationDispatchService customerNotifications;
    @MockBean private CargoApiService cargo;

    private Stock washer;
    private Stock fridge;
    private int slipCount;

    @BeforeEach
    void stockTheWarehouse() {
        washer = stock(product("Çamaşır Makinesi"), warehouseA, 5, 0);
        fridge = stock(product("Buzdolabı"), warehouseA, 5, 0);
    }

    @AfterEach
    void removeAuditRows() {
        jdbc.update("DELETE FROM audit_logs WHERE warehouse_id IN (?, ?)", warehouseA.getId(), warehouseB.getId());
    }

    // ─── Fiş tarihinden sonra stok elle düzeltilmişse ────────────────────────

    @Test
    @DisplayName("Fiş tarihinden sonra stok 5 → 3 düzeltilmişse seçim istenir ve ürünün adı yazar")
    void correctionAfterTheSlipDateNeedsADecision() throws Exception {
        correct(washer, 2);

        postSlip("""
                {"productId": %d, "quantity": 2}, {"productId": %d, "quantity": 1}
                """.formatted(washer.getProduct().getId(), fridge.getProduct().getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TRANSFER_013"))
                .andExpect(jsonPath("$.message").value("Fiş tarihinden sonra stoğu elle değiştirilmiş ürün var: "
                        + "Çamaşır Makinesi. Her biri için \"Stoktan düş\" ya da \"Yalnızca makbuza yaz\" seçin."));

        assertStock(washer, 3, 0);
        assertStock(fridge, 5, 0);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_transfers WHERE source_warehouse_id = ?",
                Integer.class, warehouseA.getId())).as("yazılan sevkiyat").isZero();
    }

    @Test
    void correctionBeforeTheSlipDateIsIgnored() {
        correct(washer, 2);

        // Düzeltmeden sonra çıkan mal: sunucu, saat farkı için birkaç dakika ileriyi kabul eder.
        ServiceHandoverRequest later = slip(null, line(washer, 2));
        later.setHandedOverAt(LocalDateTime.now().plusSeconds(2));
        save(later);

        assertStock(washer, 1, 0);
    }

    @Test
    @DisplayName("Fiş tarihinden sonraki başka çıkış ve iadesi düzeltme değildir")
    void aLaterShipmentAndItsReturnAreNotCorrections() {
        ServiceHandoverRequest today = slip(null, line(washer, 2));
        today.setPaperSlipNo(null);
        today.setHandedOverAt(null);
        giveBack(save(today), 1, null);
        assertStock(washer, 4, 0);

        enter(null, line(washer, 1));

        assertStock(washer, 3, 0);
    }

    @Test
    @DisplayName("Mal girişi, başka ürünün ve başka deponun düzeltmesi seçim istetmez")
    void onlyACorrectionOfTheSameProductAndWarehouseCounts() {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        correct(elsewhere, 2);
        correct(fridge, 2);
        stockService.addToStock(washer.getId(), 4);

        enter(null, line(washer, 2));

        assertStock(washer, 7, 0);
    }

    @Test
    void choosingToDeductLowersTheStock() {
        correct(washer, 2);

        enter(null, line(washer, 2, DEDUCT));

        assertStock(washer, 1, 0);
    }

    @Test
    void recordOnlyLeavesStockAlone() throws Exception {
        correct(washer, 2);

        postSlip("""
                {"productId": %d, "quantity": 2, "stockDecision": "RECORD_ONLY"}
                """.formatted(washer.getProduct().getId()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transfer.items[0].quantity").value(2))
                .andExpect(jsonPath("$.transfer.items[0].untouchedQuantity").value(2));

        assertStock(washer, 3, 0);
    }

    @Test
    @DisplayName("Yalnızca makbuza yazılan kalem eksik hesabına girmez, aynı makbuzdaki öbür kalem girer")
    void recordOnlyIsNotAShortage() {
        correct(washer, 5);

        Long id = enter(null, line(washer, 2, RECORD_ONLY));

        assertStock(washer, 0, 0);
        assertThat(units(id, "shortage_quantity")).containsExactly(0);

        ServiceHandoverRequest both = slip(null, line(washer, 2, RECORD_ONLY), line(washer, 1, DEDUCT));
        isRefused(() -> save(both), ErrorCode.STOCK_SHORTAGE_CONFIRMATION_REQUIRED);
        both.setAcknowledgedShortages(List.of(new AcknowledgedShortage(washer.getProduct().getId(), 1)));
        Long mixed = save(both);
        assertStock(washer, -1, 0);
        assertThat(units(mixed, "shortage_quantity")).containsExactly(0, 1);
    }

    @Test
    @DisplayName("Siparişe bağlı kalem yalnızca makbuza yazılsa da siparişin payı kapanır")
    void recordOnlyStillClosesTheOrderClaim() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 1));
        correct(oven, 2);
        assertStock(oven, 3, 1);

        enter(order, line(oven, 1, RECORD_ONLY));

        assertStock(oven, 3, 0);
        assertThat(openUnits(order)).isZero();
        assertThat(statusOf(order)).isEqualTo(OrderStatus.SHIPPED);
        deliverFromPanel(order);
        assertStock(oven, 3, 0);
    }

    // ─── Seçimin sınırları ───────────────────────────────────────────────────

    @Test
    @DisplayName("Düzeltme yokken \"yalnızca makbuza yaz\" kabul edilmez; kabul edilseydi çıkan mal hiç düşmezdi")
    void recordOnlyNeedsACorrection() {
        isRefused(() -> enter(null, line(washer, 2, RECORD_ONLY)), ErrorCode.VALIDATION_ERROR);
        // Fiş tarihinden önceki düzeltme bu malı anlatamaz.
        correct(washer, 2);
        ServiceHandoverRequest later = slip(null, line(washer, 2, RECORD_ONLY));
        later.setHandedOverAt(LocalDateTime.now().plusSeconds(2));
        isRefused(() -> save(later), ErrorCode.VALIDATION_ERROR);

        assertStock(washer, 3, 0);
    }

    @Test
    void recordOnlyNeedsAPaperSlip() {
        correct(washer, 2);
        ServiceHandoverRequest ordinary = slip(null, line(washer, 2, RECORD_ONLY));
        ordinary.setPaperSlipNo(null);

        isRefused(() -> save(ordinary), ErrorCode.VALIDATION_ERROR);

        assertStock(washer, 3, 0);
    }

    @Test
    @DisplayName("Fiş kaydedilirken yapılan düzeltme de görülür: fiş onu bekler, sonra seçim ister")
    void aCorrectionMadeWhileTheSlipIsSavedIsSeen() {
        SecurityContext admin = SecurityContextHolder.getContext();

        CompletableFuture<Throwable> slip = transactions.execute(tx -> {
            stockService.removeFromStock(washer.getId(), 2);
            stockRepository.flush();
            CompletableFuture<Throwable> running = CompletableFuture.supplyAsync(() -> {
                SecurityContextHolder.setContext(admin);
                try {
                    return catchThrowable(() -> enter(null, line(washer, 2)));
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            assertThatThrownBy(() -> running.get(700, TimeUnit.MILLISECONDS))
                    .as("fiş, stoğu değiştiren işlemi beklemeli").isInstanceOf(TimeoutException.class);
            return running;
        });

        assertThat(slip.orTimeout(20, TimeUnit.SECONDS).join())
                .isInstanceOfSatisfying(WarehouseManagementException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SLIP_STOCK_DECISION_REQUIRED));
        assertStock(washer, 3, 0);
    }

    // ─── Yalnızca makbuza yazılan kalemin sonrası ────────────────────────────

    @Test
    void deletingARecordOnlyReceiptGivesNothingBack() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, RECORD_ONLY));
        assertStock(washer, 3, 0);

        transferService.deleteTransfer(id, "kod");

        assertStock(washer, 3, 0);
    }

    @Test
    @DisplayName("Yalnızca makbuza yazılmış kalemin adedi artsa da azalsa da stok değişmez")
    void editingARecordOnlyLineKeepsStock() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, RECORD_ONLY));

        edit(id, warehouseA, line(washer, 4));
        assertStock(washer, 3, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(4);

        edit(id, warehouseA, line(washer, 1));
        assertStock(washer, 3, 0);

        transferService.deleteTransfer(id, "kod");
        assertStock(washer, 3, 0);
    }

    @Test
    @DisplayName("Bağlı siparişin payı, yalnızca makbuza yazılmış kalemin adediyle birlikte açılır ve kapanır")
    void editingALinkedRecordOnlyLineMovesOnlyTheClaim() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 2));
        correct(oven, 2);
        Long id = enter(order, line(oven, 1, RECORD_ONLY));
        assertStock(oven, 3, 1);

        edit(id, warehouseA, line(oven, 2));
        assertStock(oven, 3, 0);

        edit(id, warehouseA, line(oven, 1));
        assertStock(oven, 3, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Bir kısmı düşmüş satırda fark, düşen kısma işler")
    void aPartlyRecordedLineMovesTheDeductedPart() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, RECORD_ONLY), line(washer, 1, DEDUCT));
        assertStock(washer, 2, 0);

        // Form aynı satırın iki kalemini tek kalemde birleştirir.
        edit(id, warehouseA, line(washer, 4));
        assertStock(washer, 1, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(2);

        edit(id, warehouseA, line(washer, 1));
        assertStock(washer, 3, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(1);
    }

    @Test
    void changingItsWarehouseMakesItAnOrdinaryLine() {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, RECORD_ONLY));
        assertStock(washer, 3, 0);

        edit(id, warehouseB, line(elsewhere, 2));

        assertStock(washer, 3, 0);
        assertStock(elsewhere, 3, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(0);
        transferService.deleteTransfer(id, "kod");
        assertStock(elsewhere, 5, 0);
    }

    @Test
    void changingItsProductMakesItAnOrdinaryLine() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, RECORD_ONLY));
        assertStock(washer, 3, 0);

        edit(id, warehouseA, line(fridge, 2));

        assertStock(washer, 3, 0);
        assertStock(fridge, 3, 0);
    }

    @Test
    @DisplayName("Girilmiş adedin seçimi düzeltmede değişmez; yok sayılsaydı kullanıcı malın geri geldiğini sanırdı")
    void enteredUnitsKeepTheirDecision() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, DEDUCT), line(fridge, 2));

        isRefused(() -> edit(id, warehouseA, line(washer, 2, RECORD_ONLY), line(fridge, 2)),
                ErrorCode.VALIDATION_ERROR);
        isRefused(() -> edit(id, warehouseA, line(washer, 1, RECORD_ONLY), line(fridge, 2)),
                ErrorCode.VALIDATION_ERROR);

        assertStock(washer, 1, 0);
    }

    // ─── Makbuz düzeltilirken eklenen mal ────────────────────────────────────

    @Test
    @DisplayName("Fişe sonradan eklenen ürünün stoğu elle düzeltilmişse seçim istenir, seçilen uygulanır")
    void aProductAddedInAnEditNeedsADecision() {
        Long id = enter(null, line(washer, 1));
        correct(fridge, 2);

        assertThatThrownBy(() -> edit(id, warehouseA, line(washer, 1), line(fridge, 2)))
                .isInstanceOfSatisfying(WarehouseManagementException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SLIP_STOCK_DECISION_REQUIRED))
                .hasMessageContaining("Buzdolabı").hasMessageNotContaining("Çamaşır");
        assertStock(fridge, 3, 0);

        edit(id, warehouseA, line(washer, 1), line(fridge, 2, RECORD_ONLY));

        assertStock(washer, 4, 0);
        assertStock(fridge, 3, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(0, 2);
        transferService.deleteTransfer(id, "kod");
        assertStock(washer, 5, 0);
        assertStock(fridge, 3, 0);
    }

    @Test
    void aProductAddedWithDeductLowersTheStock() {
        Long id = enter(null, line(washer, 1));
        correct(fridge, 2);

        edit(id, warehouseA, line(washer, 1), line(fridge, 2, DEDUCT));

        assertStock(fridge, 1, 0);
    }

    @Test
    @DisplayName("Düzeltmesi olmayan ürün sorulmadan eklenir; \"yalnızca makbuza yaz\" orada da kabul edilmez")
    void aProductAddedWithoutACorrectionIsDeducted() {
        Long id = enter(null, line(washer, 1));
        isRefused(() -> edit(id, warehouseA, line(washer, 1), line(fridge, 2, RECORD_ONLY)),
                ErrorCode.VALIDATION_ERROR);

        edit(id, warehouseA, line(washer, 1), line(fridge, 2));

        assertStock(fridge, 3, 0);
    }

    @Test
    @DisplayName("Adedi değişmeyen ürün, stoğu düzeltilmiş olsa da başka ürün eklenirken sorulmaz")
    void anUnchangedLineIsNotAskedAgain() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, DEDUCT));

        edit(id, warehouseA, line(washer, 2), line(fridge, 1));

        assertStock(washer, 1, 0);
        assertStock(fridge, 4, 0);
    }

    @Test
    @DisplayName("Artırılan adet için de seçim istenir; seçim yalnızca eklenen adede işler")
    void raisedUnitsNeedADecision() {
        Long id = enter(null, line(washer, 2));
        correct(washer, 1);
        assertStock(washer, 2, 0);
        isRefused(() -> edit(id, warehouseA, line(washer, 3)), ErrorCode.SLIP_STOCK_DECISION_REQUIRED);

        edit(id, warehouseA, line(washer, 3, RECORD_ONLY));

        assertStock(washer, 2, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(1);
        transferService.deleteTransfer(id, "kod");
        assertStock(washer, 4, 0);
    }

    @Test
    @DisplayName("Mal, stoğu fişten sonra düzeltilmiş depoya alınınca da seçim istenir")
    void movingToACorrectedWarehouseNeedsADecision() {
        Stock elsewhere = stock(washer.getProduct(), warehouseB, 5, 0);
        Long id = enter(null, line(washer, 2));
        correct(elsewhere, 2);
        isRefused(() -> edit(id, warehouseB, line(elsewhere, 2)), ErrorCode.SLIP_STOCK_DECISION_REQUIRED);

        edit(id, warehouseB, line(elsewhere, 2, RECORD_ONLY));

        assertStock(washer, 5, 0);
        assertStock(elsewhere, 3, 0);
    }

    @Test
    @DisplayName("Eklenen ürünün teslimde düşmüş adedi sorulmaz ve düşmez")
    void anAddedProductOfTheDeliveredOrderNeedsNoDecision() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 1);
        Order order = delivered(2, share(oven, 1));
        Long id = enter(order, line(oven, 1));
        correct(fridge, 1);

        edit(id, warehouseA, line(oven, 1), line(fridge, 2));

        assertStock(oven, 4, 0);
        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Düzeltmede eklenen, siparişin tesliminde düşmüş kalem yalnızca makbuza yazılabilir")
    void anAddedProductOfTheDeliveredOrderMayBeRecordOnly() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 1);
        Order order = delivered(2, share(oven, 1));
        Long id = enter(order, line(oven, 1));

        edit(id, warehouseA, line(oven, 1), line(fridge, 1, RECORD_ONLY));

        assertStock(oven, 4, 0);
        assertStock(fridge, 3, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(1, 1);
        assertThat(units(id, "untouched_quantity")).containsExactly(0, 0);
    }

    @Test
    @DisplayName("Düzeltmede eklenen kalemin teslimi aşan kısmı, stok düzeltilmişse yalnızca makbuza yazılır")
    void onlyAddedUnitsBeyondTheDeliveryNeedACorrectionToBeRecordOnly() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 1);
        Order order = delivered(2, share(oven, 1));
        Long id = enter(order, line(oven, 1));

        isRefused(() -> edit(id, warehouseA, line(oven, 1), line(fridge, 3, RECORD_ONLY)),
                ErrorCode.VALIDATION_ERROR);
        assertStock(fridge, 3, 0);

        correct(fridge, 1);
        edit(id, warehouseA, line(oven, 1), line(fridge, 3, RECORD_ONLY));

        assertStock(oven, 4, 0);
        assertStock(fridge, 2, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(1, 2);
        assertThat(units(id, "untouched_quantity")).containsExactly(0, 1);
    }

    @Test
    @DisplayName("Teslimde düşen adet ürünün öbür satırına geçince stoğa dokunmayan adet eksiye inmez")
    void deliveredUnitsMovingToTheRaisedRowLeaveNothingUntouched() {
        Stock second = consignedRow(fridge.getProduct(), 5);
        Order order = delivered(2);
        Long id = enter(order, line(fridge, 2), line(second, 2));
        assertStock(second, 3, 0);
        correct(second, 1);

        edit(id, warehouseA, line(second, 3, RECORD_ONLY));

        assertStock(fridge, 3, 0);
        assertStock(second, 3, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(2);
        assertThat(units(id, "untouched_quantity")).containsExactly(0);
    }

    @Test
    void anOrdinaryReceiptHasNoDecisionInAnEdit() {
        ServiceHandoverRequest ordinary = slip(null, line(washer, 1));
        ordinary.setPaperSlipNo(null);
        Long id = save(ordinary);
        correct(fridge, 2);

        isRefused(() -> edit(id, warehouseA, line(washer, 1), line(fridge, 2, RECORD_ONLY)),
                ErrorCode.VALIDATION_ERROR);

        assertStock(fridge, 3, 0);
    }

    @Test
    void returningARecordOnlyLineAddsStock() {
        correct(washer, 2);
        Long id = enter(null, line(washer, 2, RECORD_ONLY));

        giveBack(id, 1, null);

        assertStock(washer, 4, 0);
    }

    // ─── Emanet depo: satır eksiye düşemez, ama malı zaten düşülmüş olabilir ─

    @Test
    @DisplayName("Emanet satır elle 0'a indirilmişse fiş yalnızca makbuza yazılır, stoktan düşülemez")
    void aConsignedRowCorrectedToZeroMayBeRecordOnly() {
        Stock consigned = consignedRow(product("Klima"), 2);
        correct(consigned, 2);
        isRefused(() -> enter(null, line(consigned, 2, DEDUCT)), ErrorCode.INSUFFICIENT_STOCK);

        Long id = enter(null, line(consigned, 2, RECORD_ONLY));

        assertStock(consigned, 0, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(2);
        assertThat(units(id, "shortage_quantity")).containsExactly(0);
        transferService.deleteTransfer(id, "kod");
        assertStock(consigned, 0, 0);
    }

    @Test
    @DisplayName("Emanet satır elle 0'a indirilmişse ürün, düzeltmede de yalnızca makbuza yazılarak eklenir")
    void aConsignedRowCorrectedToZeroMayBeAddedAsRecordOnly() {
        Stock consigned = consignedRow(product("Klima"), 2);
        Long id = enter(null, line(washer, 1));
        correct(consigned, 2);
        isRefused(() -> edit(id, warehouseA, line(washer, 1), line(consigned, 2, DEDUCT)),
                ErrorCode.INSUFFICIENT_STOCK);

        edit(id, warehouseA, line(washer, 1), line(consigned, 2, RECORD_ONLY));

        assertStock(washer, 4, 0);
        assertStock(consigned, 0, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(0, 2);
    }

    @Test
    @DisplayName("Emanetteki malı panelden teslim edilmiş siparişin fişi, rafta mal kalmasa da siparişin adedine çıkar")
    void theSlipOfADeliveredConsignedOrderCanBeRaisedToItsUnits() {
        Stock consigned = consignedRow(product("Klima"), 3);
        jdbc.update("UPDATE stocks SET reserved_quantity = 3 WHERE id = ?", consigned.getId());
        Order order = order(ayse, OrderStatus.PREPARING, share(consigned, 3));
        deliverFromPanel(order);
        Long id = enter(order, line(consigned, 2));
        assertStock(consigned, 0, 0);
        assertThat(offeredToTheEditForm(order)).as("formun sınıra ekleyeceği adet").containsExactly(1);

        edit(id, warehouseA, line(consigned, 3));

        assertStock(consigned, 0, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(3);
        assertThat(offeredToTheEditForm(order)).isEmpty();
        isRefused(() -> edit(id, warehouseA, line(consigned, 4)), ErrorCode.INSUFFICIENT_STOCK);
    }

    // ─── Fişin siparişi zaten teslim edildiyse ───────────────────────────────

    @Test
    @DisplayName("Teslim edilmiş siparişin fişi stoğu ikinci kez düşürmez, siparişin durumu değişmez")
    void slipOfADeliveredOrderDoesNotDeductAgain() {
        Order order = delivered(2);
        assertStock(fridge, 3, 0);
        int history = historyOf(order);

        Long id = enter(order, line(fridge, 2));

        assertStock(fridge, 3, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(2);
        assertThat(units(id, "untouched_quantity")).containsExactly(0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        assertThat(historyOf(order)).as("sipariş geçmişi").isEqualTo(history);
    }

    @Test
    @DisplayName("Pay kaydından önce panelden teslim edilmiş siparişin fişi de stoğu düşürmez")
    void slipOfAnOrderDeliveredBeforeSharesWereRecordedDoesNotDeduct() {
        Order order = oldOrder(ayse, OrderStatus.DELIVERED, fridge, 2);

        enter(order, line(fridge, 2));

        assertStock(fridge, 5, 0);
    }

    @Test
    void unitsBeyondTheDeliveredOrderAreDeducted() {
        Order order = delivered(2);

        Long id = enter(order, line(fridge, 3));

        assertStock(fridge, 2, 0);
        transferService.deleteTransfer(id, "kod");
        assertStock(fridge, 3, 0);
    }

    @Test
    void secondSlipCannotReuseTheSameDeliveredUnits() {
        Order order = delivered(3);
        enter(order, line(fridge, 2));
        assertStock(fridge, 2, 0);

        // Siparişten geriye bir adet kaldı: öbürü siparişin değildir.
        enter(order, line(fridge, 2));
        assertStock(fridge, 1, 0);

        assertThatThrownBy(() -> enter(order, line(fridge, 1)))
                .hasMessage(BusinessMessages.ORDER_STATUS_CHANGED);
        assertStock(fridge, 1, 0);
    }

    @Test
    @DisplayName("Yanlış girilen fiş silinir, stok değişmez ve doğru fiş siparişe bağlanabilir")
    void mistakenSlipOfADeliveredOrderCanBeDeleted() {
        Order order = delivered(2);
        Long mistaken = enter(order, line(fridge, 2));

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(fridge, 3, 0);
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        enter(order, line(fridge, 2));
        assertStock(fridge, 3, 0);
    }

    @Test
    @DisplayName("Siparişin payını kendisi kapatan fiş, siparişin tek teslimatıysa silinemez")
    void aSlipThatCarriesTheOrderCannotBeDeleted() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 1));
        Long id = enter(order, line(oven, 1));

        assertThatThrownBy(() -> transferService.deleteTransfer(id, "kod"))
                .hasMessageContaining("siparişin tek teslimatı");

        assertStock(oven, 4, 0);
    }

    @Test
    @DisplayName("Teslim edilmiş siparişin fişinde yalnızca siparişi aşan adet stoğu oynatır")
    void editingTheSlipOfADeliveredOrderMovesOnlyTheExtraUnits() {
        Order order = delivered(2);
        Long id = enter(order, line(fridge, 2));

        edit(id, warehouseA, line(fridge, 3));
        assertStock(fridge, 2, 0);

        edit(id, warehouseA, line(fridge, 1));
        assertStock(fridge, 3, 0);
    }

    @Test
    void returningTheSlipOfADeliveredOrderAddsStock() {
        Order order = delivered(2);
        Long id = enter(order, line(fridge, 2));

        giveBack(id, 1, TransferReturnOrderOutcome.KEEP_ORDER);

        assertStock(fridge, 4, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Fiş önce teslimde düşen adedi anlatır; geri gelip yeniden ayrılan mal siparişte kalır")
    void theSlipIsMatchedWithDeliveredUnitsBeforeReturnedOnes() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(oven, 2));
        Long receipt = handOver(order, null, warehouseA, oven.getProduct(), 1).transfer().getId();
        deliverFromPanel(order);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(oven, 4, 1);

        enter(order, line(oven, 1));

        assertStock(oven, 4, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("\"Yalnızca makbuza yaz\" da önce teslimde düşen adedi anlatır, müşteriye ayrılan malı serbest bırakmaz")
    void recordOnlyIsAlsoMatchedWithDeliveredUnitsBeforeReturnedOnes() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 2);
        Order order = deliveredWithOneBack(oven, 2);
        assertStock(oven, 4, 1);

        Long id = enter(order, line(oven, 1, RECORD_ONLY));

        assertStock(oven, 4, 1);
        assertThat(openUnits(order)).isEqualTo(1);
        assertThat(units(id, "deducted_by_order")).containsExactly(1);
        assertThat(units(id, "untouched_quantity")).containsExactly(0);
    }

    @Test
    @DisplayName("Farklı seçimli iki satırın ikisi de teslimde düşen adetle eşleşir")
    void bothLinesAreMatchedWithDeliveredUnitsBeforeReturnedOnes() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 3);
        Order order = deliveredWithOneBack(oven, 3);
        assertStock(oven, 3, 1);

        Long id = enter(order, line(oven, 1, RECORD_ONLY), line(oven, 1, DEDUCT));

        assertStock(oven, 3, 1);
        assertThat(units(id, "deducted_by_order")).containsExactly(1, 1);
    }

    @Test
    @DisplayName("Teslimde düşen adet yetmezse önce stoktan düşecek satıra yazılır")
    void theLineThatWouldDeductTakesTheDeliveredUnitFirst() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 2);
        Order order = deliveredWithOneBack(oven, 2);
        correct(oven, 1);

        Long id = enter(order, line(oven, 1, RECORD_ONLY), line(oven, 1, DEDUCT));

        assertStock(oven, 3, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(0, 1);
        assertThat(units(id, "untouched_quantity")).containsExactly(1, 0);
    }

    @Test
    @DisplayName("Fiş artırılınca eklenen adet de önce teslimde düşen adetle eşleşir")
    void raisingTheSlipAlsoMatchesDeliveredUnitsFirst() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(oven, 3));
        Long receipt = handOver(order, null, warehouseA, oven.getProduct(), 1).transfer().getId();
        deliverFromPanel(order);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        Long id = enter(order, line(oven, 1));
        assertStock(oven, 3, 1);

        edit(id, warehouseA, line(oven, 2));

        assertStock(oven, 3, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    // ─── Aynı teslimatı anlatan iki fişten biri kalkarsa ─────────────────────

    @Test
    @DisplayName("Önce yanlış fiş, sonra doğrusu girilmişse yanlış silinince stok tek fiş girilmiş gibi olur")
    void deletingTheFirstSlipHandsTheDeliveredUnitsToTheSecond() {
        Order order = delivered(3);
        Long mistaken = enter(order, line(fridge, 2));
        Long right = enter(order, line(fridge, 3));
        assertStock(fridge, 0, 0);

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(fridge, 2, 0);
        assertThat(units(right, "deducted_by_order")).containsExactly(3);
        assertThat(units(right, "order_quantity")).containsExactly(3);
        assertThat(jdbc.queryForList("SELECT quantity FROM audit_logs WHERE transfer_id = ? AND action = 'STOCK_ADD'",
                Integer.class, right)).as("stoğa dönen adedin kaydı").containsExactly(2);
        assertThatThrownBy(() -> enter(order, line(fridge, 1))).hasMessage(BusinessMessages.ORDER_STATUS_CHANGED);
        transferService.deleteTransfer(right, "kod");
        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Örtüşen iki fişten hangisi silinirse silinsin stok aynıdır")
    void eitherOverlappingSlipCanBeDeleted() {
        Order order = delivered(3);
        Long first = enter(order, line(fridge, 2));
        Long second = enter(order, line(fridge, 2));
        assertStock(fridge, 1, 0);

        transferService.deleteTransfer(second, "kod");
        assertStock(fridge, 2, 0);

        enter(order, line(fridge, 2));
        assertStock(fridge, 1, 0);
        transferService.deleteTransfer(first, "kod");
        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Yanlış fiş azaltılınca ya da ürünü değişince boşalan adet öbür fişe geçer")
    void loweringTheFirstSlipHandsTheDeliveredUnitsToTheSecond() {
        Order order = delivered(3);
        Long mistaken = enter(order, line(fridge, 2));
        Long right = enter(order, line(fridge, 3));
        assertStock(fridge, 0, 0);

        edit(mistaken, warehouseA, line(fridge, 1));
        assertStock(fridge, 1, 0);
        assertThat(units(right, "deducted_by_order")).containsExactly(2);

        edit(mistaken, warehouseA, line(washer, 1));
        assertStock(fridge, 2, 0);
        assertStock(washer, 4, 0);
    }

    @Test
    @DisplayName("Doğru fiş başka depodan girilmişse boşalan adet o deponun stoğuna döner")
    void theUnitsGoBackToTheRowTheOtherSlipDeducted() {
        Stock elsewhere = stock(fridge.getProduct(), warehouseB, 5, 0);
        Order order = delivered(3);
        Long mistaken = enter(order, line(fridge, 2));
        ServiceHandoverRequest right = slip(order, line(elsewhere, 2));
        right.setSourceWarehouseId(warehouseB.getId());
        save(right);
        assertStock(elsewhere, 4, 0);

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(fridge, 2, 0);
        assertStock(elsewhere, 5, 0);
    }

    @Test
    @DisplayName("Boşalan adet önce stoktan düşmüş satıra, artanı yalnızca makbuza yazılmış satıra geçer")
    void theDeductedLineTakesTheFreedUnitsFirst() {
        Order order = delivered(3);
        Long mistaken = enter(order, line(fridge, 2));
        correct(fridge, 1);
        Long right = enter(order, line(fridge, 2, RECORD_ONLY), line(fridge, 2, DEDUCT));
        assertStock(fridge, 0, 0);

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(fridge, 1, 0);
        assertThat(units(right, "deducted_by_order")).containsExactly(1, 2);
        assertThat(units(right, "untouched_quantity")).containsExactly(1, 0);
    }

    @Test
    @DisplayName("Öbür fişten iade alınmışsa boşalan adet, siparişe yeniden ayrılacak malı da tamamlar")
    void theOtherSlipMayAlreadyHaveAReturn() {
        Order order = delivered(3);
        Long mistaken = enter(order, line(fridge, 2));
        Long right = enter(order, line(fridge, 3));
        giveBack(right, 2, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(fridge, 2, 1);

        transferService.deleteTransfer(mistaken, "kod");

        // Yalnız doğru fiş girilseydi: teslimden 2 kalır, iki adet döner ve ikisi de siparişe ayrılırdı.
        assertStock(fridge, 4, 2);
        assertThat(openUnits(order)).isEqualTo(2);
    }

    @Test
    @DisplayName("Boşalan adet, eksiye düşmüş fişin eksiğini de kapatır")
    void theFreedUnitsCloseTheShortageOfTheOtherSlip() {
        Order order = delivered(3);
        Long mistaken = enter(order, line(fridge, 2));
        ServiceHandoverRequest request = slip(order, line(fridge, 4));
        request.setAcknowledgedShortages(List.of(new AcknowledgedShortage(fridge.getProduct().getId(), 1)));
        Long right = save(request);
        assertStock(fridge, -1, 0);
        assertThat(units(right, "shortage_quantity")).containsExactly(1);

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(fridge, 1, 0);
        assertThat(units(right, "shortage_quantity")).containsExactly(0);
    }

    @Test
    @DisplayName("Teslimde düşen adedi tutan plan iptal edilince de adet fişe geçer")
    void cancellingAPlanHandsTheDeliveredUnitsToTheSlip() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PREPARING, share(oven, 3));
        Long planned = plan(order, warehouseA, oven.getProduct(), 2).transfer().getId();
        deliverFromPanel(order);
        enter(order, line(oven, 3));
        assertStock(oven, 0, 0);

        transferService.cancelTransfer(planned, "vazgeçildi");

        assertStock(oven, 2, 0);
    }

    @Test
    @DisplayName("Silme, silinen fişte olmayan ürünün müşteriye yeniden ayrılmış malını serbest bırakmaz")
    void deletingASlipLeavesTheReservedReturnOfAnotherProduct() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 2);
        Stock hood = stock(product("Davlumbaz"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PREPARING, share(oven, 2), share(hood, 1));
        Long ovens = handOver(order, null, warehouseA, oven.getProduct(), 3).transfer().getId();
        giveBack(ovens, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        assertStock(oven, 3, 1);
        Long hoods = enter(order, line(hood, 1));

        transferService.deleteTransfer(hoods, "kod");

        assertStock(oven, 3, 1);
        assertStock(hood, 5, 1);
    }

    @Test
    @DisplayName("Silinen fişten önce çıkmış makbuzun siparişi aşan adedi o fiş yüzünden düşmemiştir, stoğa dönmez")
    void anEarlierReceiptKeepsItsExtraUnits() {
        Stock oven = stock(product("Fırın"), warehouseA, 5, 2);
        Order order = order(ayse, OrderStatus.PREPARING, share(oven, 2));
        Long returned = handOver(order, null, warehouseA, oven.getProduct(), 1).transfer().getId();
        handOver(order, null, warehouseA, oven.getProduct(), 2);
        giveBack(returned, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        deliverFromPanel(order);
        assertStock(oven, 2, 0);
        Long mistaken = enter(order, line(oven, 1));

        transferService.deleteTransfer(mistaken, "kod");

        assertStock(oven, 2, 0);
    }

    @Test
    @DisplayName("Teslimde düşen adet için seçim istenmez; siparişi aşan adet için istenir")
    void onlyUnitsBeyondTheDeliveredOrderNeedADecision() {
        Order order = delivered(2);
        correct(fridge, 1);
        assertStock(fridge, 2, 0);
        isRefused(() -> enter(order, line(fridge, 3)), ErrorCode.SLIP_STOCK_DECISION_REQUIRED);

        Long id = enter(order, line(fridge, 3, RECORD_ONLY));

        assertStock(fridge, 2, 0);
        assertThat(units(id, "deducted_by_order")).containsExactly(2);
        assertThat(units(id, "untouched_quantity")).containsExactly(1);
        transferService.deleteTransfer(id, "kod");
        assertStock(fridge, 2, 0);
        enter(order, line(fridge, 2));
        assertStock(fridge, 2, 0);
    }

    @Test
    @DisplayName("Tamamı teslimde düşmüş kalemde \"yalnızca makbuza yaz\" düzeltme olmadan da geçerlidir")
    void recordOnlyIsHarmlessWhenTheOrderAlreadyDeductedEverything() {
        Order order = delivered(2);
        isRefused(() -> enter(order, line(fridge, 3, RECORD_ONLY)), ErrorCode.VALIDATION_ERROR);

        Long id = enter(order, line(fridge, 2, RECORD_ONLY));

        assertStock(fridge, 3, 0);
        assertThat(units(id, "untouched_quantity")).containsExactly(0);
    }

    @Test
    @DisplayName("Telefonu eşleşen teslim edilmiş sipariş varken fiş, karar verilmeden kesilmez")
    void aSlipMatchingADeliveredOrderNeedsALinkDecision() {
        delivered(2);
        ServiceHandoverRequest undecided = slip(null, line(fridge, 2));
        undecided.setCustomerPhone(PHONE);

        isRefused(() -> save(undecided), ErrorCode.ORDER_LINK_DECISION_REQUIRED);
        assertStock(fridge, 3, 0);

        undecided.setOrderLinkDeclined(true);
        save(undecided);
        assertStock(fridge, 1, 0);

        // Fişsiz makbuz bugün çıkan maldır, eski teslimatla ilgisi yoktur.
        ServiceHandoverRequest today = slip(null, line(fridge, 1));
        today.setPaperSlipNo(null);
        today.setCustomerPhone(PHONE);
        save(today);
        assertStock(fridge, 0, 0);
    }

    // ─── Fişin malı siparişin başka bir makbuzunda yazılıysa ─────────────────

    @Test
    @DisplayName("Malı planlı çıkışta duran siparişin fişi sorulmadan kesilmez; plan kapanınca mal bir kez düşer")
    void aSlipForGoodsOnAnOpenPlanIsQuestioned() {
        Stock oven = stock(product("Fırın"), warehouseA, 10, 2);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 2));
        ServiceHandoverService.Result planned = plan(order, warehouseA, oven.getProduct(), 2);

        isRefusedAsAlreadyWritten(slipFromAyse(line(oven, 2)), planned);

        assertStock(oven, 10, 2);
        transferService.completeTransfer(planned.transfer().getId(), "kod");
        assertStock(oven, 8, 0);
    }

    @Test
    @DisplayName("Planla teslim edilmiş siparişin fişi sorulmadan kesilmez; ayrı bir çıkışsa bağlamadan kesilir")
    void aSlipForGoodsOfACompletedPlanIsQuestioned() {
        Stock oven = stock(product("Fırın"), warehouseA, 10, 2);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 2));
        ServiceHandoverService.Result planned = plan(order, warehouseA, oven.getProduct(), 2);
        transferService.completeTransfer(planned.transfer().getId(), "kod");
        assertThat(statusOf(order)).isEqualTo(OrderStatus.DELIVERED);
        ServiceHandoverRequest slip = slipFromAyse(line(oven, 2));

        isRefusedAsAlreadyWritten(slip, planned);
        assertStock(oven, 8, 0);

        slip.setOrderLinkDeclined(true);
        save(slip);
        assertStock(oven, 6, 0);
    }

    @Test
    @DisplayName("Fiş, malı başka makbuzda yazılı siparişe bağlanmak istenince de o makbuz söylenir")
    void linkingASlipToAnOrderCoveredByAPlanNamesTheReceipt() {
        Stock oven = stock(product("Fırın"), warehouseA, 10, 2);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 2));
        ServiceHandoverService.Result planned = plan(order, warehouseA, oven.getProduct(), 2);

        assertThatThrownBy(() -> enter(order, line(oven, 2))).as("plan açıkken")
                .hasMessage(alreadyWritten(planned));
        transferService.completeTransfer(planned.transfer().getId(), "kod");
        assertThatThrownBy(() -> enter(order, line(oven, 2))).as("plan kapandıktan sonra")
                .hasMessage(alreadyWritten(planned));
        assertStock(oven, 8, 0);
    }

    @Test
    @DisplayName("İptal edilen, başka fişle girilen ve başka ürünün çıkışı yeni fişi durdurmaz")
    void shipmentsThatCannotBeTheSlipAreNotAskedAbout() {
        Stock oven = stock(product("Fırın"), warehouseA, 10, 2);
        Order order = order(ayse, OrderStatus.PAID, share(oven, 2));
        transferService.cancelTransfer(plan(order, warehouseA, oven.getProduct(), 2).transfer().getId(), "vazgeçildi");
        enter(order, line(oven, 2));
        assertStock(oven, 8, 0);

        save(slipFromAyse(line(oven, 1)));
        save(slipFromAyse(line(washer, 1)));

        assertStock(oven, 7, 0);
        assertStock(washer, 4, 0);
    }

    // ─── Düzeltmelerin forma gösterilmesi ────────────────────────────────────

    @Test
    @DisplayName("Düzeltme eski ve yeni miktarıyla, yapanın kullanıcı adıyla döner; başka bilgi dönmez")
    void correctionsAreListedWithOldAndNewQuantity() throws Exception {
        SecurityContext admin = SecurityContextHolder.getContext();
        mockMvc.perform(put("/api/admin/stocks/{id}/remove", washer.getId()).param("quantity", "2")
                .param("note", "Fatma Demir'e gitti").with(user("ayse").roles("ADMIN"))).andExpect(status().isOk());
        SecurityContextHolder.setContext(admin);
        stockService.addToStock(washer.getId(), 4);
        correct(fridge, 1);
        // Eski Excel artışı ve miktarları ayrı alanda tutulmayan eski stok çıkarma.
        oldRecord("STOCK_ADD", 6, 1, 7, true, LocalDateTime.now().minusDays(3));
        oldRecord("STOCK_REMOVE", -3, null, null, false, LocalDateTime.now().minusDays(5));
        oldRecord("STOCK_REMOVE", -1, 9, 8, true, SLIP_DATE.minusDays(2));

        corrections(washer.getProduct().getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].oldQuantity").value(nullValue()))
                .andExpect(jsonPath("$[0].newQuantity").value(nullValue()))
                .andExpect(jsonPath("$[0].change").value(-3))
                .andExpect(jsonPath("$[1].oldQuantity").value(1))
                .andExpect(jsonPath("$[1].newQuantity").value(7))
                .andExpect(jsonPath("$[2].productId").value(washer.getProduct().getId()))
                .andExpect(jsonPath("$[2].by").value("ayse"))
                .andExpect(jsonPath("$[2].oldQuantity").value(5))
                .andExpect(jsonPath("$[2].newQuantity").value(3))
                .andExpect(jsonPath("$[2].change").value(-2))
                .andExpect(jsonPath("$[2].at").isNotEmpty())
                .andExpect(jsonPath("$[2].keys()").value(containsInAnyOrder(
                        "productId", "at", "by", "oldQuantity", "newQuantity", "change")));
    }

    @Test
    @DisplayName("Eski stok çıkarma kaydı da seçim istetir")
    void anOldRemovalRecordAlsoNeedsADecision() {
        oldRecord("STOCK_REMOVE", -2, null, null, false, LocalDateTime.now().minusDays(5));

        isRefused(() -> enter(null, line(washer, 2)), ErrorCode.SLIP_STOCK_DECISION_REQUIRED);
        enter(null, line(washer, 2, RECORD_ONLY));

        assertStock(washer, 5, 0);
    }

    @Test
    void correctionsNeedAWarehouseADateAndProducts() throws Exception {
        for (String incomplete : List.of("{}", "{\"warehouseId\": 1, \"handedOverAt\": \"2026-12-01T10:00:00\"}",
                "{\"warehouseId\": 1, \"productIds\": [1]}",
                "{\"handedOverAt\": \"2026-12-01T10:00:00\", \"productIds\": [1]}")) {
            mockMvc.perform(post("/api/admin/stock-transfers/slip-corrections")
                            .with(user("cikis").roles("STOCK_OUT"))
                            .contentType(MediaType.APPLICATION_JSON).content(incomplete))
                    .andExpect(status().isBadRequest());
        }
    }

    // ─── Yollar ──────────────────────────────────────────────────────────────

    /** Siparişe bağlanmamış, telefonu Ayşe'nin siparişiyle eşleşen fiş. */
    private ServiceHandoverRequest slipFromAyse(ServiceHandoverRequest.Item... lines) {
        ServiceHandoverRequest request = slip(null, lines);
        request.setCustomerPhone(PHONE);
        return request;
    }

    private void isRefusedAsAlreadyWritten(ServiceHandoverRequest slip, ServiceHandoverService.Result receipt) {
        assertThatThrownBy(() -> save(slip)).hasMessage(alreadyWritten(receipt))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_LINK_DECISION_REQUIRED));
    }

    private static String alreadyWritten(ServiceHandoverService.Result receipt) {
        return "Bu müşterinin siparişi için makbuz zaten var: Fırın (" + receipt.receipt().getReceiptNo() + "). "
                + "Fiş aynı çıkışa aitse yeniden girmeyin, mal stoktan iki kez düşer. "
                + "Ayrı bir çıkışsa \"Siparişe bağlama\" seçeneğiyle devam edin.";
    }

    /** "Stok çıkar". */
    private void correct(Stock row, int removed) {
        stockService.removeFromStock(row.getId(), removed);
    }

    /** Aynı ürünün ikinci satırı; yalnızca emanet depoda, başka bir müşterinin adıyla olabilir. */
    private Stock consignedRow(Product product, int quantity) {
        jdbc.update("UPDATE warehouses SET warehouse_type = 'EMANET_DEPO' WHERE id = ?", warehouseA.getId());
        Stock row = new Stock();
        row.setProduct(product);
        row.setWarehouse(warehouseA);
        row.setQuantity(quantity);
        row.setReservedQuantity(0);
        row.setCustomerName("Zeynep Ak");
        Stock saved = stockRepository.save(row);
        saved.setProduct(product);
        return saved;
    }

    /** Panelden teslim edilmiş buzdolabı siparişi: mal teslimde stoktan düşmüştür. */
    private Order delivered(int quantity, OrderLine... others) {
        jdbc.update("UPDATE stocks SET reserved_quantity = ? WHERE id = ?", quantity, fridge.getId());
        Order order = order(ayse, OrderStatus.PREPARING,
                Stream.concat(Stream.of(share(fridge, quantity)), Arrays.stream(others)).toArray(OrderLine[]::new));
        deliverFromPanel(order);
        return order;
    }

    /** Bir adedi makbuzla, kalanı panelden teslim edilmiş; makbuzdaki geri gelip yeniden ayrılmış sipariş. */
    private Order deliveredWithOneBack(Stock row, int quantity) {
        Order order = order(ayse, OrderStatus.PREPARING, share(row, quantity));
        Long receipt = handOver(order, null, warehouseA, row.getProduct(), 1).transfer().getId();
        deliverFromPanel(order);
        giveBack(receipt, 1, TransferReturnOrderOutcome.KEEP_ORDER);
        return order;
    }

    private void deliverFromPanel(Order order) {
        if (statusOf(order) != OrderStatus.SHIPPED) moveTo(order, OrderStatus.SHIPPED);
        moveTo(order, OrderStatus.DELIVERED);
    }

    private void moveTo(Order order, OrderStatus status) {
        OrderStatusUpdateRequest request = new OrderStatusUpdateRequest();
        request.setStatus(status);
        adminOrders.updateStatus(order.getId(), request);
    }

    private Long enter(Order order, ServiceHandoverRequest.Item... lines) {
        return save(slip(order, lines));
    }

    private Long save(ServiceHandoverRequest request) {
        return handoverService.handOver(request, "admin").transfer().getId();
    }

    private ServiceHandoverRequest slip(Order order, ServiceHandoverRequest.Item... lines) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(warehouseA.getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setOrderId(order == null ? null : order.getId());
        request.setPaperSlipNo("F-" + ++slipCount);
        request.setHandedOverAt(SLIP_DATE);
        request.setItems(Arrays.asList(lines));
        return request;
    }

    private static ServiceHandoverRequest.Item line(Stock row, int quantity) {
        return line(row, quantity, null);
    }

    private static ServiceHandoverRequest.Item line(Stock row, int quantity, SlipStockDecision decision) {
        ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
        line.setProductId(row.getProduct().getId());
        line.setStockId(row.getId());
        line.setQuantity(quantity);
        line.setStockDecision(decision);
        return line;
    }

    private void edit(Long transferId, Warehouse source, ServiceHandoverRequest.Item... lines) {
        HandoverContentsUpdateRequest request = new HandoverContentsUpdateRequest();
        request.setSourceWarehouseId(source.getId());
        request.setItems(Arrays.asList(lines));
        request.setReason("yanlış yazılmış");
        handoverService.editContents(transferId, request, "admin");
    }

    private void giveBack(Long transferId, int quantity, TransferReturnOrderOutcome outcome) {
        TransferReturnRequest.Item line = new TransferReturnRequest.Item();
        line.setTransferItemId(jdbc.queryForObject(
                "SELECT id FROM stock_transfer_items WHERE stock_transfer_id = ?", Long.class, transferId));
        line.setQuantity(quantity);
        TransferReturnRequest request = new TransferReturnRequest();
        // Aynı saat vuruşunda girilen iade, yuvarlanan çıkış saatinden önce görünebilir.
        request.setReturnedAt(LocalDateTime.now().plusSeconds(1));
        request.setReason(TransferReturnReason.UNDELIVERED);
        request.setOrderOutcome(outcome);
        request.setItems(List.of(line));
        transferService.recordReturn(transferId, request);
    }

    private ResultActions postSlip(String items) throws Exception {
        SecurityContext admin = SecurityContextHolder.getContext();
        try {
            return mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                    .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON).content("""
                            {"sourceWarehouseId": %d, "customerFullName": "Fatma Demir",
                             "customerPhone": "05001234567", "customerAddress": "Niğde",
                             "paperSlipNo": "F-0", "handedOverAt": "%s", "items": [%s]}
                            """.formatted(warehouseA.getId(), SLIP_DATE.format(JSON_DATE), items)));
        } finally {
            SecurityContextHolder.setContext(admin);
        }
    }

    private ResultActions corrections(Long productId) throws Exception {
        return mockMvc.perform(post("/api/admin/stock-transfers/slip-corrections")
                .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON).content("""
                        {"warehouseId": %d, "handedOverAt": "%s", "productIds": [%d]}
                        """.formatted(warehouseA.getId(), SLIP_DATE.format(JSON_DATE), productId)));
    }

    private void oldRecord(String action, int change, Integer before, Integer after, boolean correction,
                           LocalDateTime at) {
        jdbc.update("INSERT INTO audit_logs (action, entity_type, entity_id, username, warehouse_id, product_id, "
                        + "quantity, old_quantity, new_quantity, correction, created_at) "
                        + "VALUES (?, 'Stock', ?, 'eski', ?, ?, ?, ?, ?, ?, ?)",
                action, washer.getId(), warehouseA.getId(), washer.getProduct().getId(), change, before, after,
                correction, at);
    }

    // ─── Okuma ───────────────────────────────────────────────────────────────

    /** Düzeltme formunun sorduğu: siparişin tesliminde düşmüş, hiçbir makbuza yazılmamış adetler. */
    private List<Integer> offeredToTheEditForm(Order order) {
        OrderLinkSuggestionRequest request = new OrderLinkSuggestionRequest();
        request.setOrderId(order.getId());
        request.setIncludeDelivered(true);
        return orderSuggestions.suggest(request).stream().flatMap(found -> found.lines().stream())
                .map(OrderLinkSuggestionDto.Line::deductedByOrder).toList();
    }

    private static void isRefused(ThrowingCallable action, ErrorCode expected) {
        assertThatThrownBy(action).isInstanceOfSatisfying(WarehouseManagementException.class,
                e -> assertThat(e.getErrorCode()).as(e.getMessage()).isEqualTo(expected));
    }

    private void assertStock(Stock row, int quantity, int reserved) {
        assertThat(stockRepository.findById(row.getId()).orElseThrow())
                .as("%s: adet, rezerve", row.getProduct().getName())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private OrderStatus statusOf(Order order) {
        return orderRepository.findStatusById(order.getId()).orElseThrow();
    }

    private int openUnits(Order order) {
        return allocationRepository.findByOrderId(order.getId()).stream()
                .mapToInt(OrderStockAllocation::remaining).sum();
    }

    private int historyOf(Order order) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM order_status_history WHERE order_id = ?",
                Integer.class, order.getId());
    }

    /** Kalemlerin bir sütunu, kalem sırasıyla. */
    private List<Integer> units(Long transferId, String column) {
        return jdbc.queryForList("SELECT " + column + " FROM stock_transfer_items WHERE stock_transfer_id = ? "
                + "ORDER BY id", Integer.class, transferId);
    }
}
