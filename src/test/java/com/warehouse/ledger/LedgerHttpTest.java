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
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Düzeltme, iptal, geçmiş, gün kapatma, banka ödemesi ve okuma uçları HTTP üzerinden: istek gövdesi
 * ve parametreler alanlara bağlanmalı ve reddin sebebi doğru durum koduyla dönmeli. Servis testleri ikisini de görmez.
 */
@AutoConfigureMockMvc
class LedgerHttpTest extends LedgerTestBase {

    private static final String ENTRIES = "/api/admin/gunluk/entries/";
    private static final String LIST = "/api/admin/gunluk/entries";
    private static final String DAY = "/api/admin/gunluk/day";
    private static final String SUMMARY = "/api/admin/gunluk/expenses/summary";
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
    void theAuditIsFilteredByItsParameters() throws Exception {
        String audit = "/api/admin/gunluk/audit";

        send("ADMIN", "admin", get(audit + "?from=2026-12-28&to=2026-12-28&action=CREATE&type=SALE&changedBy=admin"
                + "&branchId=" + sale.branchId() + "&page=0&size=5"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].changedBy").value("admin"))
                .andExpect(jsonPath("$.content[0].after.amount").value(100.0))
                .andExpect(jsonPath("$.content[0].entry.id").value(sale.id()));
        send("ADMIN", "admin", get(audit + "?action=CANCEL"), null)
                .andExpect(jsonPath("$.totalElements").value(0));
        send("ADMIN", "admin", get(audit + "/people"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("admin"));
        send("FINANCE", "kayitci", get(audit), null).andExpect(status().isForbidden());
        send("FINANCE", "kayitci", get(audit + "/people"), null).andExpect(status().isForbidden());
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

    @Test
    void theDayTheListAndTheSummaryAreRead() throws Exception {
        send("FINANCE", "kayitci", get(DAY).param("date", "2026-12-28"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-12-28"))
                .andExpect(jsonPath("$.totals.cashSales").value(100.0))
                .andExpect(jsonPath("$.income[0].id").value(sale.id()))
                .andExpect(jsonPath("$.registers[0].registerId").value(kasa.getId()))
                .andExpect(jsonPath("$.registers[0].closable").value(false))
                .andExpect(jsonPath("$.registers[0].locked").value(false));
        send("FINANCE", "kayitci", get(LIST).param("from", "2026-12-01").param("to", "2026-12-28")
                .param("registerId", kasa.getId().toString()).param("type", "SALE").param("method", "CASH")
                .param("createdBy", "admin").param("q", "").param("bankId", "")
                .param("includeCancelled", "true").param("size", "1"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(sale.id()))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.metadata.totals.sales").value(100.0));
        send("FINANCE", "kayitci", get(LIST + "/creators"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("admin"));
        send("FINANCE", "kayitci", get(SUMMARY).param("from", "2026-12-01"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0.0))
                .andExpect(jsonPath("$.lines").isEmpty());
    }

    @Test
    void aReadAnswersMissingOrBadRequest() throws Exception {
        String branchId = kasa.getBranch().getId().toString();

        send("FINANCE", "yabanci", get(DAY).param("date", "2026-12-28").param("branchId", branchId), null)
                .andExpect(status().isNotFound());
        send("FINANCE", "yabanci", get(LIST).param("branchId", branchId), null).andExpect(status().isNotFound());
        send("FINANCE", "yabanci", get(SUMMARY).param("branchId", branchId), null).andExpect(status().isNotFound());
        send("ADMIN", "admin", get(DAY), null).andExpect(status().isBadRequest());
        send("ADMIN", "admin", get(DAY).param("date", "28.12.2026"), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("ECOM_002"));
        for (String[] wrong : new String[][]{{"from", "28.12.2026"}, {"type", "YOK"}, {"branchId", "abc"},
                {"includeCancelled", "belki"}, {"page", "abc"}}) {
            send("ADMIN", "admin", get(LIST).param(wrong[0], wrong[1]), null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("ECOM_002"))
                    .andExpect(jsonPath("$.message").value(startsWith("İstek geçersiz.")))
                    .andExpect(jsonPath("$.fieldErrors").doesNotExist());
        }
        send("ADMIN", "admin", get(LIST).param("from", "2026-12-28").param("to", "2026-12-01"), null)
                .andExpect(status().isBadRequest());
    }

    @Test
    void anInstalmentSaleIsCollectedRescheduledAndRead() throws Exception {
        String base = "/api/admin/gunluk";
        String create = """
                {"requestId":"6f1c1f0e-3a52-4b8e-9d57-2f6b7a1c0d12","type":"SALE","method":"INSTALMENT",
                 "date":"2026-12-28","amount":1000,"registerId":%d,"customerName":"Ayşe Yılmaz",
                 "customerPhone":"0532 111 22 33","downPayment":{"amount":200,"method":"CASH"},
                 "instalments":[{"dueDate":"2027-01-31","amount":400},{"dueDate":"2027-02-28","amount":400}]}
                """.formatted(kasa.getId());
        String body = send("FINANCE", "kayitci", post(LIST), create)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerName").value("Ayşe Yılmaz"))
                .andExpect(jsonPath("$.checkable").value(false))
                .andReturn().getResponse().getContentAsString();
        long planId = objectMapper.readTree(body).get("planId").asLong();
        long version = objectMapper.readTree(body).get("version").asLong();
        String plan = base + "/plans/" + planId;

        send("FINANCE", "kayitci", get(base + "/plans").param("state", "OPEN").param("q", "yılmaz"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].remaining").value(800.0))
                .andExpect(jsonPath("$.metadata.totals.receivable").value(800.0))
                .andExpect(jsonPath("$.metadata.totals.openCount").value(1));
        send("ADMIN", "admin", get(base + "/plans").param("state", "YOK"), null).andExpect(status().isBadRequest());
        send("FINANCE", "kayitci", get(plan), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instalments[0].state").value("PAID"))
                .andExpect(jsonPath("$.collections[0].amount").value(200.0))
                .andExpect(jsonPath("$.collectable").value(true));
        send("FINANCE", "yabanci", get(plan), null).andExpect(status().isNotFound());
        String reschedule = "{\"version\":%d,\"instalments\":[{\"dueDate\":\"2027-03-31\",\"amount\":800}]}"
                .formatted(version);
        send("FINANCE", "yabanci", put(plan + "/instalments"), reschedule).andExpect(status().isNotFound());
        send("FINANCE", "kayitci", put(plan + "/instalments"), reschedule).andExpect(status().isForbidden());
        send("ADMIN", "admin", put(plan + "/instalments"), reschedule)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.row.nextDueDate").value("2027-03-31"))
                .andExpect(jsonPath("$.entry.version").value(version + 1));
        send("ADMIN", "admin", put(plan + "/instalments"), reschedule).andExpect(status().isConflict());
        send("FINANCE", "kayitci", get(base + "/customers").param("q", "yil"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].phone").value("0532 111 22 33"));
    }

    @Test
    void entriesAreCheckedAndABankIsRead() throws Exception {
        String base = "/api/admin/gunluk";
        String check = "{\"checked\":true,\"entries\":[{\"id\":%d,\"version\":%d}]}"
                .formatted(sale.id(), sale.version());
        send("FINANCE", "kayitci", post(LIST + "/check"), check).andExpect(status().isForbidden());
        send("FINANCE", "yabanci", post(LIST + "/check"), check).andExpect(status().isNotFound());
        send("ADMIN", "admin", post(LIST + "/check"), check)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated[0].checkedBy").value("admin"))
                .andExpect(jsonPath("$.skipped").isEmpty());
        send("ADMIN", "admin", get(LIST).param("unchecked", "true"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());

        String bank = """
                {"name":"Deneme Bankası","iban":"TR33 0006 1005 1978 6457 8413 26","commissionRate":1.99,
                 "openingBalance":500,"openingDate":"2026-12-01"}
                """;
        send("FINANCE", "kayitci", post(base + "/banks"), bank).andExpect(status().isForbidden());
        String body = send("ADMIN", "admin", post(base + "/banks"), bank)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.iban").value("TR330006100519786457841326"))
                .andReturn().getResponse().getContentAsString();
        String movements = base + "/banks/" + objectMapper.readTree(body).get("id").asLong() + "/movements";
        send("ADMIN", "admin", get(movements).param("from", "2026-12-01"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.totals.in").value(0.0))
                .andExpect(jsonPath("$.metadata.totals.balance").value(500.0));
        send("FINANCE", "kayitci", get(movements), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metadata.totals.balance").isEmpty());
        send("FINANCE", "yabanci", get(movements), null).andExpect(status().isNotFound());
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
