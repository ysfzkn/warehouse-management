package com.warehouse.ledger;

import com.warehouse.dto.ledger.CheckRequest;
import com.warehouse.dto.ledger.CheckResultDto;
import com.warehouse.dto.ledger.CustomerDto;
import com.warehouse.dto.ledger.DayViewDto.ChecksDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.service.ledger.CustomerSuggestionService;
import com.warehouse.service.ledger.EntryCheckService;
import com.warehouse.service.ledger.LedgerQueryService;
import com.warehouse.service.ledger.SettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.List;

import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_RECEIVABLE;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * İşaret, kişinin ekranda gördüğü hâle konur: kayıt arada değiştiyse konmaz, sonradan değişirse
 * kalkar. Müşteri önerisi de yalnızca görülen kayıtlardan gelir.
 */
class EntryCheckServiceTest extends InstalmentTestBase {

    @Autowired
    private EntryCheckService checkService;
    @Autowired
    private LedgerQueryService queryService;
    @Autowired
    private SettlementService settlementService;
    @Autowired
    private CustomerSuggestionService customerService;

    @Test
    void aCheckKeepsTheVersionAndAnEditRemovesIt() {
        LedgerRequests request = cashSale();
        LedgerEntryDto sale = create(request);

        LedgerEntryDto checked = check(true, sale).updated().get(0);
        assertThat(checked.checkedBy()).isEqualTo("admin");
        assertThat(checked.checkedAt()).isEqualTo(TODAY.atTime(12, 0));
        assertThat(checked.version()).isEqualTo(sale.version());

        LedgerEntryDto same = entryService.update(sale.id(), request.version(sale.version()).build());
        assertThat(same.checkedAt()).as("değişmeyen kayıtta işaret kalır").isNotNull();
        LedgerEntryDto edited = entryService.update(sale.id(), request.amount("150").version(sale.version()).build());
        assertThat(edited.checkedAt()).isNull();
        assertThat(edited.checkedBy()).isNull();

        CheckResultDto stale = check(true, sale);
        assertThat(stale.updated()).isEmpty();
        assertThat(stale.skipped()).containsExactly(sale.id());
    }

    @Test
    void theFirstCheckerStaysAndUncheckingClears() {
        LedgerEntryDto sale = create(cashSale());
        grant("yoneten", merkez, MANAGE);
        check(true, sale);

        login("yoneten", "FINANCE");
        assertThat(check(true, sale).updated().get(0).checkedBy()).isEqualTo("admin");
        assertThat(check(false, sale).updated().get(0).checkedAt()).isNull();
    }

    @Test
    void cancelledEntriesAreSkippedAndClosedDaysAreNot() {
        LedgerEntryDto cancelled = cancel(create(cashSale()));
        LedgerEntryDto sale = create(cashSale());
        close(kasa, "1100");

        CheckResultDto result = check(true, cancelled, sale);

        assertThat(result.skipped()).containsExactly(cancelled.id());
        assertThat(result.updated()).extracting(LedgerEntryDto::id).containsExactly(sale.id());
    }

    @Test
    void theDayCountsWhatIsShownAndTheListFindsTheRest() {
        LedgerEntryDto sale = create(cashSale());
        LedgerEntryDto open = create(cashSale());
        create(LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId()));
        check(true, sale);

        assertThat(queryService.day(TODAY, null).checks()).isEqualTo(new ChecksDto(2, 1));
        assertThat(queryService.entries(LedgerFilters.all().type(SALE).unchecked().withCancelled().build(), 0, 10)
                .getContent()).extracting(LedgerEntryDto::id).containsExactly(open.id());
    }

    @Test
    void everyBranchOfTheEntryMustBeManaged() {
        LedgerEntryDto sale = create(cashSale());
        LedgerEntryDto moved = create(LedgerRequests.of(REGISTER_TRANSFER).register(kasa.getId())
                .counter(subeKasa.getId()));
        LedgerEntryDto here = create(cardSale("100"));
        LedgerEntryDto there = create(cardSale("50").register(subeKasa.getId()));
        LedgerEntryDto payout = settlementService.settle(SettlementRequests.of(here, there).build()).entry();
        grant("yoneten", merkez, MANAGE);
        grant("yoneten", sube, RECORD);
        grant("ikisi", merkez, MANAGE);
        grant("ikisi", sube, MANAGE);

        login("yoneten", "FINANCE");
        assertThat(checkable()).containsExactlyInAnyOrder(sale.id(), here.id());
        assertThat(check(true, sale).updated()).hasSize(1);
        assertRejected(() -> check(true, sale, moved), UNAUTHORIZED_ACTION);
        assertRejected(() -> check(true, payout), UNAUTHORIZED_ACTION);

        login("ikisi", "FINANCE");
        assertThat(checkable()).contains(moved.id(), payout.id());
        assertThat(check(true, moved, payout).updated()).hasSize(2);
    }

    @Test
    void oneHiddenEntryHidesTheWholeRequest() {
        LedgerEntryDto sale = create(cashSale());
        LedgerEntryDto hidden = create(cashSale().register(subeKasa.getId()));
        grant("yoneten", merkez, MANAGE);
        login("yoneten", "FINANCE");

        assertRejected(() -> check(true, sale, hidden), RESOURCE_NOT_FOUND);
        assertRejected(() -> check(true, sale, sale), INVALID_VALUE);
        assertRejected(() -> check(true), INVALID_VALUE);
        assertThat(queryService.day(TODAY, null).checks().checked()).isZero();
    }

    // --- Müşteri önerisi ---

    @Test
    void suggestionsComeFromVisibleEntriesByNameOrPhone() {
        create(cashSale().customer("Işıl  ÇELİK", "+90 (532) 111-22-33"));
        create(cashSale().customer("Işıl ÇELİK", "+90 (532) 111-22-33"));
        create(cashSale().customer("Mehmet Kaya", null).description("Işıl için"));
        create(cashSale().customer("Şubenin Işıl", null).register(subeKasa.getId()));
        cancel(create(cashSale().customer("Işıl Yanlış", null)));
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");

        CustomerDto expected = new CustomerDto("Işıl ÇELİK", "+90 (532) 111-22-33");
        assertThat(customerService.suggest("isil cel")).containsExactly(expected);
        assertThat(customerService.suggest("IŞIL")).containsExactly(expected);
        assertThat(customerService.suggest("0532 111")).containsExactly(expected);
        assertThat(customerService.suggest("admin")).isEmpty();
        assertThat(customerService.suggest("i")).isEmpty();
        assertThat(customerService.suggest(null)).isEmpty();
        login("yabanci", "FINANCE");
        assertThat(customerService.suggest("isil")).isEmpty();
    }

    @Test
    void theNewestEightAreSuggested() {
        for (int i = 0; i < 10; i++) {
            create(cashSale().customer("Müşteri " + i, null));
        }

        assertThat(customerService.suggest("musteri")).hasSize(8).first().isEqualTo(new CustomerDto("Müşteri 9", null));
    }

    private LedgerRequests cashSale() {
        return LedgerRequests.of(SALE).method(CASH).register(kasa.getId());
    }

    private List<Long> checkable() {
        return queryService.entries(LedgerFilters.all().build(), 0, 50).getContent().stream()
                .filter(LedgerEntryDto::checkable).map(LedgerEntryDto::id).toList();
    }

    private CheckResultDto check(boolean checked, LedgerEntryDto... entries) {
        return checkService.check(new CheckRequest(checked, Arrays.stream(entries)
                .map(entry -> new CheckRequest.Line(entry.id(), entry.version())).toList()));
    }
}
