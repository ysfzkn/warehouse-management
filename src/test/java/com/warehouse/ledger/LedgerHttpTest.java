package com.warehouse.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.security.JwtService;
import com.warehouse.service.ledger.LedgerEntryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;

import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Düzeltme, iptal, geçmiş ve gün kapatma uçları HTTP üzerinden: istek gövdesi alanlara
 * bağlanmalı ve reddin sebebi doğru durum koduyla dönmeli. Servis testleri ikisini de görmez.
 */
@AutoConfigureMockMvc
class LedgerHttpTest extends LedgerTestBase {

    private static final String ENTRIES = "/api/admin/gunluk/entries/";
    private static final String CLOSINGS = "/api/admin/gunluk/closings";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private ObjectMapper objectMapper;

    private CashRegister kasa;
    private LedgerEntryDto sale;

    @BeforeEach
    void setUpLedger() {
        Branch merkez = branch("Merkez");
        kasa = register(merkez, new BigDecimal("1000.00"));
        grant("kayitci", merkez, RECORD);
        login("admin", "ADMIN");
        sale = entryService.create(LedgerRequests.of(SALE).register(kasa.getId()).method(CASH).build());
    }

    @Test
    void anEntryIsEditedCancelledAndItsHistoryRead() throws Exception {
        String edit = """
                {"type":"SALE","date":"2026-12-28","amount":150.5,"method":"CASH","registerId":%d,"version":%d}
                """.formatted(kasa.getId(), sale.version());

        send("ADMIN", "admin", put(ENTRIES + sale.id()), edit)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(150.5));
        send("ADMIN", "admin", put(ENTRIES + sale.id()), edit)
                .andExpect(status().isConflict());
        send("ADMIN", "admin", post(ENTRIES + sale.id() + "/cancel"),
                "{\"reason\":\"Yanlış\",\"version\":%d}".formatted(sale.version() + 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelReason").value("Yanlış"));
        send("ADMIN", "admin", get(ENTRIES + sale.id() + "/history"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("UPDATE"))
                .andExpect(jsonPath("$[1].action").value("CANCEL"));
    }

    @Test
    void anEntryAnswersForbiddenOrMissingByTheCallersRight() throws Exception {
        String cancel = "{\"reason\":\"Yanlış\",\"version\":%d}".formatted(sale.version());

        send("FINANCE", "kayitci", post(ENTRIES + sale.id() + "/cancel"), cancel)
                .andExpect(status().isForbidden());
        send("FINANCE", "yabanci", post(ENTRIES + sale.id() + "/cancel"), cancel)
                .andExpect(status().isNotFound());
        send("FINANCE", "yabanci", put(ENTRIES + sale.id()), "{\"version\":0}")
                .andExpect(status().isNotFound());
        send("FINANCE", "yabanci", get(ENTRIES + sale.id() + "/history"), null)
                .andExpect(status().isNotFound());
    }

    @Test
    void aDayIsClosedAndReopened() throws Exception {
        String close = """
                {"registerId":%d,"date":"2026-12-28","counted":1050,"expected":1100}
                """.formatted(kasa.getId());

        send("FINANCE", "kayitci", post(CLOSINGS), close).andExpect(status().isForbidden());
        send("FINANCE", "yabanci", post(CLOSINGS), close).andExpect(status().isNotFound());
        String body = send("ADMIN", "admin", post(CLOSINGS), close)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registerId").value(kasa.getId()))
                .andExpect(jsonPath("$.date").value("2026-12-28"))
                .andExpect(jsonPath("$.difference").value(-50.0))
                .andExpect(jsonPath("$.reopenable").value(true))
                .andReturn().getResponse().getContentAsString();
        send("ADMIN", "admin", post(CLOSINGS), close).andExpect(status().isConflict());

        String reopen = CLOSINGS + "/" + objectMapper.readTree(body).get("id").asLong() + "/reopen";
        send("FINANCE", "kayitci", post(reopen), "{\"reason\":\"Yanlış\"}").andExpect(status().isForbidden());
        send("FINANCE", "yabanci", post(reopen), "{\"reason\":\"Yanlış\"}").andExpect(status().isNotFound());
        send("ADMIN", "admin", post(reopen), "{\"reason\":\"Yanlış\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reopenable").value(false));
    }

    private ResultActions send(String role, String username, MockHttpServletRequestBuilder request, String body)
            throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.generateToken(username, role));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request);
    }
}
