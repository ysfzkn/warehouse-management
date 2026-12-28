package com.warehouse.service;

import com.warehouse.constants.BusinessMessages;
import com.warehouse.dto.HandoverContentsUpdateRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.enums.OrderStatus;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Depo çıkış makbuzu, siparişin malını siparişe bağlı olarak ve bir kez düşmeli.
 *
 * <p>Bağlanmadan kesilen makbuz stoğu kendisi düşürüyor, sipariş teslim edilince aynı mal ikinci
 * kez düşüyordu. Form açıkken iptal edilen siparişe bağlanan makbuz da olmayan bir payı
 * kapatmaya çalışıyordu.</p>
 */
class HandoverOrderLinkTest extends OrderReservationFixture {

    private static final String STRANGER_PHONE = "05001234567";

    @Autowired private TransactionTemplate transactions;
    @Autowired private MockMvc mockMvc;

    @Test
    @DisplayName("Müşterinin kendi siparişine ayrılmış son adet, siparişe bağlanınca çıkar")
    void customersOwnReservedUnitCanLeave() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 1, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));

        issue(linkedTo(order, fridge, 1));

        assertStock(fridge, 0, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Bağlı makbuzdan sonra sipariş teslim edilince stok ikinci kez düşmez")
    void linkedReceiptThenDeliveredOrderDeductsOnce() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PREPARING, share(fridge, 1));

        issue(linkedTo(order, fridge, 1));
        assertStock(fridge, 4, 0);
        allocationService.deliverRemaining(order);

        assertStock(fridge, 4, 0);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = OrderStatus.class, names = {"PENDING_PAYMENT", "PAID", "PREPARING", "SHIPPED"})
    @DisplayName("Telefonu eşleşen açık sipariş varken karar verilmeden makbuz kesilmez")
    void matchingPhoneRequiresADecision(OrderStatus status) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        order(ayse, status, share(fridge, 1));

        assertThatThrownBy(() -> issue(request(PHONE, fridge, 1)))
                .isInstanceOfSatisfying(WarehouseManagementException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_LINK_DECISION_REQUIRED));

        assertStock(fridge, 5, 1);
        assertNoReceipt();
    }

    @Test
    @DisplayName("İleri tarihli çıkış da karar ister")
    void aPlannedExitAlsoRequiresADecision() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        order(ayse, OrderStatus.PAID, share(fridge, 1));
        ServiceHandoverRequest planned = request(PHONE, fridge, 1);
        planned.setScheduledDeliveryAt(LocalDateTime.now().plusDays(3));

        assertThatThrownBy(() -> issue(planned))
                .hasMessage(ErrorCode.ORDER_LINK_DECISION_REQUIRED.getMessage());

        assertStock(fridge, 5, 1);
    }

    @Test
    @DisplayName("Seçim yapamayan istemci de ne yapacağını söyleyen 409 alır")
    void aClientWithoutTheChoiceGetsAClearConflict() throws Exception {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        order(ayse, OrderStatus.PAID, share(fridge, 1));

        mockMvc.perform(post("/api/admin/stock-transfers/service-handover")
                        .with(user("cikis").roles("STOCK_OUT")).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceWarehouseId": %d, "customerFullName": "Ayşe Yılmaz",
                                 "customerPhone": "0555 987 65 43", "customerAddress": "Niğde",
                                 "items": [{"productId": %d, "quantity": 1}]}
                                """.formatted(warehouseA.getId(), fridge.getProduct().getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("TRANSFER_011"))
                .andExpect(jsonPath("$.message").value(
                        "Bu müşterinin açık siparişi var. Siparişi seçin ya da bağlamadan devam edin."));

        assertStock(fridge, 5, 1);
    }

    @Test
    @DisplayName("\"Siparişe bağlama\" seçilince mal sıradan çıkar, siparişin payı durur")
    void decliningTheLinkIsAccepted() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));
        ServiceHandoverRequest request = request(PHONE, fridge, 1);
        request.setOrderLinkDeclined(true);

        issue(request);

        assertStock(fridge, 4, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Telefonu ya da ürünü tutmayan sipariş karar istetmez")
    void unrelatedOrdersNeedNoDecision() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Stock oven = stock(product("Fırın"), warehouseA, 5, 0);
        order(ayse, OrderStatus.PAID, share(fridge, 1));

        issue(request(STRANGER_PHONE, fridge, 1));
        issue(request(PHONE, oven, 1));

        assertStock(fridge, 4, 1);
        assertStock(oven, 4, 0);
    }

    @Test
    @DisplayName("Ödemesi beklenen siparişe bağlanamaz")
    void unpaidOrderIsRejected() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PENDING_PAYMENT, share(fridge, 1));

        assertThatThrownBy(() -> issue(linkedTo(order, fridge, 1)))
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining(BusinessMessages.CONFIRM_PAYMENT_FIRST);

        assertStock(fridge, 5, 1);
        assertNoReceipt();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = OrderStatus.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"PENDING_PAYMENT", "PAID", "PREPARING", "SHIPPED"})
    @DisplayName("Form açıkken kapanan siparişe bağlanamaz, stok değişmez")
    void orderClosedWhileTheFormWasOpenIsRejected(OrderStatus closedAs) {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));
        ServiceHandoverRequest openForm = linkedTo(order, fridge, 1);
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", closedAs.name(), order.getId());

        assertThatThrownBy(() -> issue(openForm))
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining("Siparişin durumu değişti");

        assertStock(fridge, 5, 1);
        assertNoReceipt();
    }

    @Test
    @DisplayName("Makbuzla aynı anda iptal edilen sipariş: iptal beklenir, sonra kayıt reddedilir")
    void orderCancelledWhileTheFormWasOpenIsRejected() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));
        ServiceHandoverRequest openForm = linkedTo(order, fridge, 1);

        CompletableFuture<Throwable> receipt = transactions.execute(tx -> {
            Order cancelling = orderRepository.findByIdForUpdate(order.getId()).orElseThrow();
            allocationService.releaseRemaining(cancelling, "iptal");
            cancelling.setStatus(OrderStatus.CANCELLED);
            orderRepository.saveAndFlush(cancelling);
            CompletableFuture<Throwable> running = CompletableFuture.supplyAsync(() -> {
                loginAsAdmin();
                try {
                    return catchThrowable(() -> issue(openForm));
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            assertThatThrownBy(() -> running.get(700, TimeUnit.MILLISECONDS))
                    .as("makbuz, siparişi kilitleyen iptali beklemeli").isInstanceOf(TimeoutException.class);
            return running;
        });

        assertThat(receipt.orTimeout(20, TimeUnit.SECONDS).join())
                .isInstanceOf(WarehouseManagementException.class)
                .hasMessageContaining("Siparişin durumu değişti");
        assertStock(fridge, 5, 0);
        assertNoReceipt();
    }

    @Test
    @DisplayName("Siparişten fazla ve farklı ürün sıradan kalem gibi düşer")
    void unitsBeyondTheOrderLeaveAsOrdinaryStock() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 1);
        Stock oven = stock(product("Fırın"), warehouseA, 5, 0);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));

        issue(linkedTo(order, fridge, 3, item(oven, 2)));

        assertStock(fridge, 2, 0);
        assertStock(oven, 3, 0);
        assertThat(openUnits(order)).isZero();
    }

    @Test
    @DisplayName("Başka depodan çıkınca eski deponun rezervesi yalnızca çıkan adet kadar açılır")
    void anotherWarehouseReleasesOnlyTheUnitsThatLeft() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5, 0);
        Stock inB = stock(fridge, warehouseB, 5, 3);
        Order order = order(ayse, OrderStatus.PAID, share(inB, 3));

        issue(linkedTo(order, inA, 2));

        assertStock(inA, 3, 0);
        assertStock(inB, 5, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Bağlanan makbuz stok yetmiyorsa bu aşamada hâlâ reddedilir")
    void aLinkedReceiptStillNeedsEnoughStock() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 2, 2);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 1));
        order(mehmet, OrderStatus.PAID, share(fridge, 1));

        assertThatThrownBy(() -> issue(linkedTo(order, fridge, 2)))
                .isInstanceOfSatisfying(WarehouseManagementException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_STOCK));

        assertStock(fridge, 2, 2);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    @Test
    @DisplayName("Bağlı makbuzun içeriği düzeltilebilir; azalan adet siparişe geri ayrılır")
    void theContentsOfALinkedReceiptCanBeCorrected() {
        Stock fridge = stock(product("Buzdolabı"), warehouseA, 5, 3);
        Order order = order(ayse, OrderStatus.PAID, share(fridge, 3));
        Long transferId = issue(linkedTo(order, fridge, 3)).transfer().getId();
        HandoverContentsUpdateRequest correction = new HandoverContentsUpdateRequest();
        correction.setSourceWarehouseId(warehouseA.getId());
        correction.setItems(List.of(item(fridge, 2)));
        correction.setReason("yanlış girildi");

        handoverService.editContents(transferId, correction, "admin");

        assertStock(fridge, 3, 1);
        assertThat(openUnits(order)).isEqualTo(1);
    }

    // ─── Yardımcılar ─────────────────────────────────────────────────────────

    private ServiceHandoverService.Result issue(ServiceHandoverRequest request) {
        return handoverService.handOver(request, "admin");
    }

    private ServiceHandoverRequest linkedTo(Order order, Stock stock, int quantity,
                                            ServiceHandoverRequest.Item... others) {
        ServiceHandoverRequest request = request(PHONE, stock, quantity, others);
        request.setOrderId(order.getId());
        return request;
    }

    private static ServiceHandoverRequest request(String phone, Stock stock, int quantity,
                                                  ServiceHandoverRequest.Item... others) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(stock.getWarehouse().getId());
        request.setCustomerFullName("Ayşe Yılmaz");
        request.setCustomerPhone(phone);
        request.setCustomerAddress("Kale Mah. Niğde");
        List<ServiceHandoverRequest.Item> items = new ArrayList<>(List.of(item(stock, quantity)));
        items.addAll(List.of(others));
        request.setItems(items);
        return request;
    }

    private static ServiceHandoverRequest.Item item(Stock stock, int quantity) {
        ServiceHandoverRequest.Item item = new ServiceHandoverRequest.Item();
        item.setStockId(stock.getId());
        item.setProductId(stock.getProduct().getId());
        item.setQuantity(quantity);
        return item;
    }

    private void assertStock(Stock stock, int quantity, int reserved) {
        assertThat(stockRepository.findById(stock.getId()).orElseThrow())
                .as("stok satırı %s: adet, rezerve", stock.getId())
                .extracting(Stock::getQuantity, Stock::getReservedQuantity)
                .containsExactly(quantity, reserved);
    }

    private void assertNoReceipt() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_transfers WHERE source_warehouse_id = ?",
                Integer.class, warehouseA.getId())).as("yarım kalan çıkış kaydı").isZero();
    }

    private int openUnits(Order order) {
        return allocationRepository.findByOrderId(order.getId()).stream()
                .mapToInt(OrderStockAllocation::remaining).sum();
    }

    private static void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", "pw", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }
}
