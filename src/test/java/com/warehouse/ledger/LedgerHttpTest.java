package com.warehouse.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.repository.ledger.BankRepository;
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
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Düzeltme, iptal, geçmiş, gün kapatma ve banka ödemesi uçları HTTP üzerinden: istek gövdesi
 * alanlara bağlanmalı ve reddin sebebi doğru durum koduyla dönmeli. Servis testleri ikisini de görmez.
 */
@AutoConfigureMockMvc
class LedgerHttpTest extends LedgerTestBase {

    private static final String ENTRIES = "/api/admin/gunluk/entries/";
    private static final String CLOSINGS = "/api/admin/gunluk/closings";
    private static final String PENDING = "/api/admin/gunluk/pending";
    private static final String SETTLEMENTS = "/api/admin/gunluk/settlements";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private BankRepository bankRepository;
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

    @Test
    void aBankPayoutIsSettledReadAndUndone() throws Exception {
        Bank bank = new Bank();
        bank.setName("Deneme Bankası");
        bankRepository.save(bank);
        LedgerEntryDto cardSale = entryService.create(LedgerRequests.of(SALE).register(kasa.getId())
                .method(CARD).bank(bank.getId()).amount("10000").build());
        String settle = """
                {"requestId":"6f1c1f0e-3a52-4b8e-9d57-2f6b7a1c0d11","bankId":%d,"date":"2026-12-28",
                 "netAmount":7850,"refundDeducted":2000,"expectedGross":10000,"entryIds":[%d]}
                """.formatted(bank.getId(), cardSale.id());

        send("ADMIN", "admin", get(PENDING), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bankName").value("Deneme Bankası"))
                .andExpect(jsonPath("$[0].total").value(10000.0))
                .andExpect(jsonPath("$[0].entries[0].id").value(cardSale.id()));
        send("FINANCE", "kayitci", post(SETTLEMENTS), settle).andExpect(status().isForbidden());
        send("FINANCE", "yabanci", post(SETTLEMENTS), settle).andExpect(status().isNotFound());
        String body = send("ADMIN", "admin", post(SETTLEMENTS), settle)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entry.commission").value(150.0))
                .andExpect(jsonPath("$.gross").value(10000.0))
                .andReturn().getResponse().getContentAsString();

        String settlement = SETTLEMENTS + "/" + objectMapper.readTree(body).at("/entry/id").asLong();
        String cancel = "{\"reason\":\"Yanlış\",\"version\":%d}"
                .formatted(objectMapper.readTree(body).at("/entry/version").asLong());
        send("FINANCE", "kayitci", get(settlement), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sales[0].id").value(cardSale.id()))
                .andExpect(jsonPath("$.cancellable").value(false));
        send("FINANCE", "yabanci", get(settlement), null).andExpect(status().isNotFound());
        send("FINANCE", "kayitci", post(settlement + "/cancel"), cancel).andExpect(status().isForbidden());
        send("ADMIN", "admin", post(settlement + "/cancel"), cancel)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entry.cancelReason").value("Yanlış"));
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
