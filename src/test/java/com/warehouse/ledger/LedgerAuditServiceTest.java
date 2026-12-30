package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingDto;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.LedgerAuditDto;
import com.warehouse.dto.ledger.LedgerAuditFilter;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerAuditService;
import com.warehouse.service.ledger.LedgerEntryService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.warehouse.enums.ledger.LedgerEntryType.CASH_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * İşlem kayıtları denetimin tek kaynağıdır: bir işlemin eksik kalması ya da başka mağazanın
 * işleminin görünmesi fark edilmez, çünkü ekranda yalnızca var olanlar yazar.
 */
class LedgerAuditServiceTest extends LedgerTestBase {

    private static final LocalDate TOMORROW = TODAY.plusDays(1);

    @Autowired
    private LedgerAuditService auditService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private DayClosingService closingService;
    @Autowired
    private EntityManager entityManager;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private CashRegister subeKasa;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, new BigDecimal("1000.00"));
        subeKasa = register(sube, new BigDecimal("1000.00"));
        login("admin", "ADMIN");
    }

    @Test
    void everyStepOfAnEntryIsListedNewestFirst() {
        LedgerRequests request = cashSale(kasa).description("Koltuk");
        LedgerEntryDto created = create(request);
        LedgerEntryDto updated = entryService.update(created.id(),
                request.amount("150").version(created.version()).build());
        entryService.cancel(created.id(), new CancelRequest("İki kez girilmiş", updated.version()));

        List<LedgerAuditDto> rows = list(filter(null, null, null, null));

        assertThat(rows).extracting(LedgerAuditDto::action).containsExactly("CANCEL", "UPDATE", "CREATE");
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.changedBy()).isEqualTo("admin");
            assertThat(row.entry().id()).isEqualTo(created.id());
        });
        assertThat(rows.get(0).reason()).isEqualTo("İki kez girilmiş");
        assertThat(rows.get(0).before().get("amount").decimalValue()).isEqualByComparingTo("150");
        assertThat(rows.get(1).before().get("amount").decimalValue()).isEqualByComparingTo("100");
        assertThat(rows.get(1).after().get("amount").decimalValue()).isEqualByComparingTo("150");
        assertThat(rows.get(2).after().get("amount").decimalValue()).isEqualByComparingTo("100");
    }

    @Test
    void closingAndReopeningADayIsListedOnceWithoutTheDifferenceEntry() {
        DayClosingDto closed = closingService.close(new DayClosingRequest(kasa.getId(), TODAY,
                new BigDecimal("950"), new BigDecimal("1000")));
        closingService.reopen(closed.id(), new CancelRequest("Yanlış saydım", null));

        List<LedgerAuditDto> rows = list(filter(null, null, null, null));

        assertThat(rows).extracting(LedgerAuditDto::action).containsExactly("REOPEN", "CLOSE");
        assertThat(rows.get(1).entry()).isNull();
        assertThat(rows.get(1).after().get("branchName").asText()).isEqualTo("Merkez");
        assertThat(rows.get(1).after().get("counted").decimalValue()).isEqualByComparingTo("950");
        assertThat(rows.get(0).before().get("branchName").asText()).isEqualTo("Merkez");
    }

    @Test
    void eachFilterNarrowsTheList() {
        LedgerEntryDto koltuk = create(cashSale(kasa).description("Koltuk"));
        create(LedgerRequests.of(CASH_IN).register(subeKasa.getId()).description("Bozuk para"));
        login("mudur", "FINANCE");
        grant("mudur", merkez, MANAGE);
        when(clock.now()).thenReturn(TOMORROW.atTime(0, 0));
        entryService.cancel(koltuk.id(), new CancelRequest("Müşteri vazgeçti", koltuk.version()));
        login("admin", "ADMIN");

        assertThat(actions(filter(null, null, null, null))).containsExactly("CANCEL", "CREATE", "CREATE");
        assertThat(actions(filter(merkez.getId(), null, null, null))).containsExactly("CANCEL", "CREATE");
        assertThat(actions(filter(null, "CREATE", null, null))).containsExactly("CREATE", "CREATE");
        assertThat(actions(filter(null, null, CASH_IN, null))).containsExactly("CREATE");
        assertThat(actions(filter(null, null, null, "mudur"))).containsExactly("CANCEL");
        assertThat(actions(new LedgerAuditFilter(null, TODAY, null, null, null, null, null)))
                .containsExactly("CREATE", "CREATE");
        assertThat(actions(new LedgerAuditFilter(TOMORROW, null, null, null, null, null, null)))
                .containsExactly("CANCEL");
        assertThat(actions(new LedgerAuditFilter(null, null, null, null, null, null, "VAZGEÇTİ")))
                .containsExactly("CANCEL");
        assertThat(actions(new LedgerAuditFilter(null, null, null, null, null, null, "bozuk")))
                .containsExactly("CREATE");
        assertThat(auditService.people()).containsExactly("admin", "mudur");
    }

    @Test
    void aManagerSeesOnlyTheirStoresAndNoHiddenNames() {
        create(cashSale(kasa));
        create(cashSale(subeKasa));
        create(LedgerRequests.of(REGISTER_TRANSFER).register(kasa.getId()).counter(subeKasa.getId()));
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");

        List<LedgerAuditDto> rows = list(filter(null, null, null, null));

        assertThat(rows).hasSize(2);
        assertThat(rows).noneSatisfy(row -> assertThat(row.after().toString()).contains("Şube"));
        assertThat(rows.toString()).doesNotContain("Şube");
    }

    @Test
    void onlyAManagerReadsTheAudit() {
        grant("kayitci", merkez, RECORD);
        grant("mudur", merkez, MANAGE);

        login("kayitci", "FINANCE");
        assertRejected(() -> list(filter(null, null, null, null)), UNAUTHORIZED_ACTION);
        assertRejected(() -> auditService.people(), UNAUTHORIZED_ACTION);

        login("mudur", "FINANCE");
        grant("mudur", sube, RECORD);
        assertRejected(() -> list(filter(sube.getId(), null, null, null)), UNAUTHORIZED_ACTION);
    }

    /** V125 öncesi girişin ilk hâli yazılmamıştı; ilk düzeltmenin önceki hâlinden bulunur. */
    @Test
    void anOldEntryShowsItsFirstValues() {
        LedgerRequests request = cashSale(kasa);
        LedgerEntryDto created = create(request);
        entryService.update(created.id(), request.amount("150").version(created.version()).build());
        LedgerEntryDto untouched = create(cashSale(kasa).amount("70"));
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE ledger_history SET after_json = NULL WHERE action = 'CREATE'")
                .executeUpdate();
        entityManager.clear();

        List<LedgerAuditDto> rows = list(filter(null, "CREATE", null, null));

        assertThat(rows).extracting(row -> row.after().get("amount").decimalValue().intValue())
                .containsExactly(70, 100);
        assertThat(rows.get(0).subjectId()).isEqualTo(untouched.id());
    }

    private static LedgerAuditFilter filter(Long branchId, String action, LedgerEntryType type, String changedBy) {
        return new LedgerAuditFilter(null, null, branchId, action, type, changedBy, null);
    }

    private List<LedgerAuditDto> list(LedgerAuditFilter filter) {
        return auditService.list(filter, null, null).getContent();
    }

    private List<String> actions(LedgerAuditFilter filter) {
        return list(filter).stream().map(LedgerAuditDto::action).toList();
    }

    private static LedgerRequests cashSale(CashRegister register) {
        return LedgerRequests.of(SALE).register(register.getId()).method(CASH);
    }

    private LedgerEntryDto create(LedgerRequests request) {
        return entryService.create(request.build());
    }
}
