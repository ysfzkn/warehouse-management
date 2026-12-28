package com.warehouse.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Günlük Kullanıcısı gerçek bir JWT ile sınanır: rol {@link JwtAuthenticationFilter} içindeki
 * izinli listede yoksa kişi giriş yapar ama her isteği reddedilir, ve {@code @WithMockUser}
 * filtreyi atladığı için bunu göremez.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerRoleTokenTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;

    @Test
    void financeTokenReachesLedgerButNotStock() throws Exception {
        String bearer = "Bearer " + jwtService.generateToken("ayse", "FINANCE");

        mockMvc.perform(get("/api/admin/gunluk/me").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasAccess").value(false));
        mockMvc.perform(post("/api/admin/gunluk/banks").header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Yeni\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/stocks").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
    }
}
