package com.warehouse.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sipariş önerisi müşteri adı ve sipariş numarası gösterir; yalnızca makbuz kesebilen görür.
 *
 * <p>Transfer uçlarının genel kuralı stok giriş rolüne de açık. Öneri ucu o kurala düşerse stok
 * giriş rolü açık siparişleri okuyabilirdi. Rezerve dökümü ise stok ekranını gören herkese
 * açıktır.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HandoverOrderLinkSecurityTest {

    private static final String SLIP_QUESTION =
            "{\"warehouseId\": -1, \"handedOverAt\": \"2026-12-01T10:00:00\", \"productIds\": [-1]}";

    @Autowired private MockMvc mockMvc;

    /** Bu projede yönetim uçları girişsiz isteğe de 403 döner. */
    @Test
    void suggestionsAreClosedToStockInAndAnonymous() throws Exception {
        mockMvc.perform(suggestions().with(user("giris").roles("STOCK_IN"))).andExpect(status().isForbidden());
        mockMvc.perform(suggestions()).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "STOCK_OUT"})
    void whoeverCanIssueAReceiptSeesSuggestions(String role) throws Exception {
        mockMvc.perform(suggestions().with(user("cikis").roles(role))).andExpect(status().isOk());
    }

    /** Olmayan satır 404 döner: istek yetki katmanını geçmiş demektir. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "STOCK_IN", "STOCK_OUT"})
    void whoeverSeesTheStockScreenSeesTheBreakdown(String role) throws Exception {
        mockMvc.perform(breakdown().with(user("depo").roles(role))).andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(roles = "CUSTOMER")
    void theBreakdownIsClosedToOutsiders() throws Exception {
        mockMvc.perform(breakdown()).andExpect(status().isForbidden());
    }

    /**
     * Metot güvenliği gövde okunduktan sonra çalışır: bozuk gövdeye 400 yerine 403 dönmesi,
     * isteği URL kuralının tek başına durdurduğunu gösterir.
     */
    @Test
    void theUrlRuleAloneStopsStockIn() throws Exception {
        mockMvc.perform(post("/api/admin/stock-transfers/order-suggestions").with(user("giris").roles("STOCK_IN"))
                .contentType(MediaType.APPLICATION_JSON).content("{bozuk")).andExpect(status().isForbidden());
    }

    /** Teslim onayı siparişi teslim eder ve kapıda ödemeyi tahsil edilmiş yapar. */
    @Test
    void confirmingAReceiptIsClosedToStockIn() throws Exception {
        mockMvc.perform(confirmation("{\"receivedByName\":\"Ayşe\"}").with(user("giris").roles("STOCK_IN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(confirmation("{bozuk").with(user("giris").roles("STOCK_IN")))
                .andExpect(status().isForbidden());
        assertThat(guardOf(DeliveryReceiptController.class, "confirm")).isEqualTo("hasAnyRole('ADMIN', 'STOCK_OUT')");
    }

    /** Bozuk gövdeye 400: istek yetki katmanını geçmiş demektir. */
    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "STOCK_OUT"})
    void whoeverCanIssueAReceiptCanConfirmIt(String role) throws Exception {
        mockMvc.perform(confirmation("{bozuk").with(user("cikis").roles(role))).andExpect(status().isBadRequest());
    }

    /** Fiş düzeltmeleri, stoğu değiştiren kullanıcının adını gösterir. */
    @Test
    void slipCorrectionsAreClosedToStockInAndAnonymous() throws Exception {
        mockMvc.perform(slipCorrections(SLIP_QUESTION).with(user("giris").roles("STOCK_IN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(slipCorrections(SLIP_QUESTION)).andExpect(status().isForbidden());
        mockMvc.perform(slipCorrections("{bozuk").with(user("giris").roles("STOCK_IN")))
                .andExpect(status().isForbidden());
        assertThat(guardOf(StockTransferController.class, "slipCorrections"))
                .isEqualTo("hasAnyRole('ADMIN', 'STOCK_OUT')");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "STOCK_OUT"})
    void whoeverCanEnterASlipSeesItsCorrections(String role) throws Exception {
        mockMvc.perform(slipCorrections(SLIP_QUESTION).with(user("cikis").roles(role))).andExpect(status().isOk());
    }

    /** URL kuralı silinse de uçlar kapalı kalmalı. */
    @Test
    void bothEndpointsAreAlsoGuardedOnTheMethod() {
        assertThat(guardOf(StockTransferController.class, "suggestOrders"))
                .isEqualTo("hasAnyRole('ADMIN', 'STOCK_OUT')");
        assertThat(guardOf(StockController.class, "getReservations"))
                .isEqualTo("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT')");
    }

    private static String guardOf(Class<?> controller, String method) {
        return Arrays.stream(controller.getDeclaredMethods()).filter(m -> m.getName().equals(method))
                .map(m -> m.getAnnotation(PreAuthorize.class)).findFirst()
                .map(PreAuthorize::value).orElse("yok");
    }

    private static MockHttpServletRequestBuilder suggestions() {
        return post("/api/admin/stock-transfers/order-suggestions")
                .contentType(MediaType.APPLICATION_JSON).content("{\"productIds\":[-1]}");
    }

    private static MockHttpServletRequestBuilder slipCorrections(String body) {
        return post("/api/admin/stock-transfers/slip-corrections")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder confirmation(String body) {
        return post("/api/admin/stock-transfers/{id}/receipt/confirm", Long.MAX_VALUE)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder breakdown() {
        return get("/api/admin/stocks/{id}/reservations", Long.MAX_VALUE);
    }
}
