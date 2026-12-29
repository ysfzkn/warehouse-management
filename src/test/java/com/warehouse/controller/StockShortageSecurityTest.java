package com.warehouse.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Eksik listeleri müşteri adı ve sipariş numarası taşır: stok ekranını gören görür, başkası görmez.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StockShortageSecurityTest {

    private static final String[] LISTS = {"/api/admin/stocks/supply-needs", "/api/admin/stocks/negative"};

    @Autowired private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "STOCK_IN", "STOCK_OUT"})
    void whoeverSeesTheStockScreenSeesBothLists(String role) throws Exception {
        for (String list : LISTS) {
            mockMvc.perform(get(list).with(user("depo").roles(role))).andExpect(status().isOk());
        }
    }

    /** Bu projede yönetim uçları girişsiz isteğe de 403 döner. */
    @Test
    void bothListsAreClosedToOutsiders() throws Exception {
        for (String list : LISTS) {
            mockMvc.perform(get(list).with(user("musteri").roles("CUSTOMER"))).andExpect(status().isForbidden());
            mockMvc.perform(get(list)).andExpect(status().isForbidden());
        }
    }

    /** URL kuralı silinse de uçlar kapalı kalmalı. */
    @ParameterizedTest
    @ValueSource(strings = {"getSupplyNeeds", "getNegativeStocks"})
    void bothListsAreAlsoGuardedOnTheMethod(String method) {
        assertThat(Arrays.stream(StockController.class.getDeclaredMethods()).filter(m -> m.getName().equals(method))
                .map(m -> m.getAnnotation(PreAuthorize.class).value()))
                .containsExactly("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT')");
    }
}
