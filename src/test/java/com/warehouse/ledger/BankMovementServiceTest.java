package com.warehouse.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.BankDto;
import com.warehouse.dto.ledger.BankMovementDto;
import com.warehouse.dto.ledger.BankMovementDto.Direction;
import com.warehouse.dto.ledger.BankMovementDto.TotalsDto;
import com.warehouse.dto.ledger.BankRequest;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.service.ledger.BankMovementService;
import com.warehouse.service.ledger.BankService;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.LedgerQueryService;
import com.warehouse.service.ledger.LedgerSetupService;
import com.warehouse.service.ledger.SettlementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_DEPOSIT;
import static com.warehouse.enums.ledger.LedgerEntryType.BANK_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.BANK_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.BANK_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.EXPENSE;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.BANK;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.TRANSFER;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hesabın hareketleri ve bakiyesi: yalnızca hesaptan gerçekten geçen para sayılmalı, bakiye ve
 * virman yönetici olmayana hiçbir yoldan görünmemeli.
 */
class BankMovementServiceTest extends InstalmentTestBase {

    /** Yayımlanmış örnek IBAN; gerçek bir hesap değildir. */
    private static final String IBAN = "TR330006100519786457841326";

    @Autowired
    private BankMovementService movementService;
    @Autowired
    private BankService bankService;
    @Autowired
    private LedgerSetupService setupService;
    @Autowired
    private LedgerQueryService queryService;
    @Autowired
    private SettlementService settlementService;
    @Autowired
    private CashBalanceService cashBalance;
    @Autowired
    private ExpenseCategoryRepository categoryRepository;

    private Bank other;
    private ExpenseCategory category;

    @BeforeEach
    void setUpBanks() {
        other = bank("Öteki Banka");
        category = new ExpenseCategory();
        category.setName("Deneme gideri");
        categoryRepository.save(category);
    }

    @Test
    void aTransferBetweenBanksChangesOnlyTheTwoBalances() {
        open(bank, "10000", TODAY);
        open(other, "-500", TODAY);

        create(transfer("5000"));

        assertThat(totals(bank)).isEqualTo(new TotalsDto(money("0"), money("5000"), money("5000"), TODAY));
        assertThat(totals(other)).isEqualTo(new TotalsDto(money("5000"), money("0"), money("4500"), TODAY));
        assertThat(movements(bank).getContent().get(0).direction()).isEqualTo(Direction.OUT);
        assertThat(movements(other).getContent().get(0).direction()).isEqualTo(Direction.IN);
        DayViewDto day = queryService.day(TODAY, null);
        assertThat(day.totals().sales()).isEqualTo(money("0"));
        assertThat(day.totals().expenses()).isEqualTo(money("0"));
        assertThat(day.transfers()).singleElement()
                .extracting(LedgerEntryDto::counterBankName).isEqualTo("Öteki Banka");
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1000");
        assertThat(queryService.entries(LedgerFilters.all().bank(other.getId()).build(), 0, 10).getContent()).hasSize(1);
    }

    @Test
    void aCollectionWithoutAPlanEntersTheAccountOnlyWhenItIsATransfer() {
        open(bank, "1000", TODAY);
        create(unplannedCollection("300").method(TRANSFER).bank(bank.getId()).branch(merkez.getId()));
        create(unplannedCollection("200").method(CARD).bank(bank.getId()).branch(merkez.getId()));
        create(unplannedCollection("100"));

        assertThat(totals(bank)).isEqualTo(new TotalsDto(money("300"), money("0"), money("1300"), TODAY));
        assertThat(movements(bank).getContent()).singleElement()
                .extracting(row -> row.entry().customerName()).isEqualTo("Murat Demir");
    }

    @Test
    void theDayListsEveryBankMovementUnderTransfers() {
        create(transfer("5"));
        create(bankEntry(true, "6"));
        create(bankEntry(false, "7"));

        assertThat(queryService.day(TODAY, null).transfers()).extracting(LedgerEntryDto::type)
                .containsExactlyInAnyOrder(BANK_TRANSFER, BANK_IN, BANK_OUT);
    }

    /** Kartla satış ve kartla gider hesaptan o gün geçmez. */
    @Test
    void onlyMoneyThatPassesThroughTheAccountIsCounted() {
        open(bank, "100", TODAY);
        create(LedgerRequests.of(SALE).method(TRANSFER).bank(bank.getId()).register(kasa.getId()).amount("1000"));
        LedgerEntryDto card = create(cardSale("500"));
        create(cardSale("77"));
        settlementService.settle(SettlementRequests.of(card).net("490").build());
        create(LedgerRequests.of(BANK_DEPOSIT).bank(bank.getId()).register(kasa.getId()).amount("30"));
        create(bankEntry(true, "8"));
        create(collection(create(plannedSale("50").due(TODAY, "50")), "50").method(TRANSFER).bank(bank.getId()));
        create(expense("200").method(TRANSFER));
        create(expense("60").method(CARD));
        create(bankEntry(false, "9"));
        cancel(create(bankEntry(false, "4000")));

        assertThat(totals(bank)).isEqualTo(new TotalsDto(money("1578"), money("209"), money("1469"), TODAY));
        assertThat(movements(bank).getTotalElements()).isEqualTo(7);
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("970");
    }

    /** Senet ve otomatik ödeme gibi: havaleyle aynı biçimde hesaptan düşer, kasaya dokunmaz. */
    @Test
    void anExpensePaidFromTheBankLeavesTheAccount() {
        open(bank, "1000", TODAY);
        LedgerEntryDto paid = create(expense("300").method(BANK));

        assertThat(paid.method()).isEqualTo(BANK);
        assertThat(paid.registerId()).isNull();
        assertThat(totals(bank)).isEqualTo(new TotalsDto(money("0"), money("300"), money("700"), TODAY));
        assertThat(movements(bank).getTotalElements()).isEqualTo(1);
        assertThat(cashBalance.balance(kasa.getId(), TODAY)).isEqualByComparingTo("1000");
        assertThat(queryService.day(TODAY, null).totals().expenses()).isEqualTo(money("300"));
    }

    @Test
    void paidFromTheBankIsOnlyForExpenses() {
        assertRejected(() -> create(cardSale("100").method(BANK)), INVALID_VALUE);
        LedgerEntryDto plan = create(plannedSale("50").due(TODAY, "50"));
        assertRejected(() -> create(collection(plan, "50").method(BANK).bank(bank.getId())), INVALID_VALUE);
        assertRejected(() -> create(plannedSale("50").down("10", BANK, bank.getId()).due(TODAY, "40")),
                INVALID_VALUE);
        assertRejected(() -> create(expense("100").method(BANK).bank(null)), REQUIRED_FIELD_MISSING);
    }

    @Test
    void theBalanceStartsOnItsOpeningDayWhateverThePeriodShown() {
        create(bankEntry(true, "1").on(TODAY.minusDays(3)));
        create(bankEntry(true, "10").on(TODAY.minusDays(2)));
        create(bankEntry(true, "100"));
        assertThat(totals(bank).balance()).isNull();

        open(bank, "1000", TODAY.minusDays(2));

        TotalsDto today = (TotalsDto) movementService.movements(bank.getId(), TODAY, TODAY, 0, 10)
                .getMetadata().get("totals");
        assertThat(today).isEqualTo(new TotalsDto(money("100"), money("0"), money("1110"), TODAY.minusDays(2)));
        assertThat(totals(bank).in()).isEqualTo(money("111"));
        assertRejected(() -> movementService.movements(bank.getId(), TODAY, TODAY.minusDays(1), 0, 10), INVALID_VALUE);
    }

    @Test
    void otherPeopleSeeNeitherTheBalanceNorTheTransferNorTheOtherBranch() {
        open(bank, "10000", TODAY);
        LedgerEntryDto transfer = create(transfer("5000"));
        create(bankEntry(true, "10"));
        create(bankEntry(true, "700").register(subeKasa.getId()));
        grant("yoneten", merkez, MANAGE);

        login("yoneten", "FINANCE");
        assertThat(totals(bank)).isEqualTo(new TotalsDto(money("10"), money("0"), null, null));
        assertThat(movements(bank).getContent()).hasSize(1);
        assertThat(setupService.setup().banks()).filteredOn(b -> b.id().equals(bank.getId())).singleElement()
                .satisfies(b -> {
                    assertThat(b.iban()).isEqualTo(IBAN);
                    assertThat(b.openingBalance()).isNull();
                    assertThat(b.openingDate()).isNull();
                });
        assertThat(queryService.day(TODAY, null).transfers()).extracting(LedgerEntryDto::amount)
                .containsExactly(money("10"));
        assertRejected(() -> entryService.history(transfer.id()), RESOURCE_NOT_FOUND);
        assertRejected(() -> cancel(transfer), RESOURCE_NOT_FOUND);
        assertRejected(() -> create(transfer("1")), UNAUTHORIZED_ACTION);

        login("yabanci", "FINANCE");
        assertRejected(() -> movements(bank), RESOURCE_NOT_FOUND);
    }

    @Test
    void bankEntriesNeedADescriptionAndTheRightOfARecorder() {
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");

        assertThat(create(bankEntry(true, "10")).editable()).isTrue();
        assertRejected(() -> create(bankEntry(false, "10").description(" ")), REQUIRED_FIELD_MISSING);
        assertRejected(() -> create(bankEntry(false, "10").register(subeKasa.getId())), RESOURCE_NOT_FOUND);
    }

    @Test
    void aTransferIsEditedByTheAdminAndNeedsTwoBanks() {
        LedgerRequests request = transfer("5000");
        LedgerEntryDto created = create(request);

        assertRejected(() -> create(transfer("1").counterBank(bank.getId())), INVALID_VALUE);
        LedgerEntryDto edited = entryService.update(created.id(),
                request.bank(other.getId()).counterBank(bank.getId()).version(created.version()).build());

        assertThat(edited.counterBankId()).isEqualTo(bank.getId());
        assertThat(entryService.history(created.id())).singleElement().satisfies(change ->
                assertThat(change.after().at("/counterBankName").asText()).isEqualTo("Deneme Bankası"));
    }

    // --- Kart kesintisi ---

    @Test
    void theExpectedCommissionIsNoExpenseUntilTheMoneyArrives() {
        LedgerEntryDto sale = create(cardSale("10000").commission("200"));

        assertThat(queryService.day(TODAY, null).totals().expenses()).isEqualTo(money("0"));
        assertThat(settlementService.pending().get(0).expectedNet()).isEqualTo(money("9800"));
        settlementService.settle(SettlementRequests.of(sale).net("9800").build());

        assertThat(queryService.day(TODAY, null).totals().expenses()).isEqualTo(money("200"));
    }

    @Test
    void theExpectedCommissionBelongsToCardMoneyAndStaysBelowIt() {
        assertRejected(() -> create(cardSale("100").commission("100")), INVALID_VALUE);
        assertRejected(() -> create(cardSale("100").commission("-1")), INVALID_VALUE);
        assertRejected(() -> create(cardSale("100").method(TRANSFER).commission("1")), INVALID_VALUE);
        assertRejected(() -> create(expense("100").method(CARD).commission("1")), INVALID_VALUE);

        assertThat(create(cardSale("100").commission("0")).expectedCommission()).isEqualTo(money("0"));
        assertThat(create(cardSale("100")).expectedCommission()).isNull();
    }

    // --- Banka tanımı ---

    @Test
    void theIbanIsStoredWithoutBlanksAndEveryFieldIsWritten() {
        BankDto saved = bankService.update(bank.getId(), new BankRequest("Deneme Bankası", null,
                " tr33 0006 1005 1978 6457 8413 26 ", new BigDecimal("2.5"), new BigDecimal("-10"), TODAY));

        assertThat(saved).isEqualTo(new BankDto(bank.getId(), "Deneme Bankası", true, IBAN, money("2.5"),
                money("-10"), TODAY));
        assertThat(bankService.update(bank.getId(), new BankRequest("Deneme Bankası", null, null, null, null, null)))
                .isEqualTo(new BankDto(bank.getId(), "Deneme Bankası", true, null, null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TR330006100519786457841327", "TR33000610051978645784132", "DE89370400440532013000", "x"})
    void aWrongIbanIsRejected(String iban) {
        assertRejected(() -> bankService.create(new BankRequest("Yeni", true, iban, null, null, null)), INVALID_VALUE);
    }

    @Test
    void theRateAndTheOpeningAreChecked() {
        assertRejected(() -> save("50.01", null, null), INVALID_VALUE);
        assertRejected(() -> save("-1", null, null), INVALID_VALUE);
        assertRejected(() -> save("1.234", null, null), INVALID_VALUE);
        assertRejected(() -> save(null, "10", null), INVALID_VALUE);
        assertRejected(() -> save(null, null, TODAY), INVALID_VALUE);
        assertRejected(() -> save(null, "10", TODAY.plusDays(1)), INVALID_VALUE);
        assertRejected(() -> save(null, "-1000000000000", TODAY), INVALID_VALUE);
    }

    private BankDto save(String rate, String balance, LocalDate date) {
        return bankService.create(new BankRequest("Yeni", true, null, decimal(rate), decimal(balance), date));
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private void open(Bank account, String balance, LocalDate date) {
        bankService.update(account.getId(), new BankRequest(account.getName(), true, IBAN, null,
                new BigDecimal(balance), date));
    }

    private LedgerRequests transfer(String amount) {
        return LedgerRequests.of(BANK_TRANSFER).bank(bank.getId()).counterBank(other.getId()).amount(amount);
    }

    private LedgerRequests bankEntry(boolean in, String amount) {
        return LedgerRequests.of(in ? BANK_IN : BANK_OUT).bank(bank.getId()).register(kasa.getId()).amount(amount)
                .description("Kredi kartı borcu");
    }

    private LedgerRequests expense(String amount) {
        return LedgerRequests.of(EXPENSE).bank(bank.getId()).register(kasa.getId()).category(category.getId())
                .amount(amount);
    }

    private PagedResponse<BankMovementDto> movements(Bank account) {
        return movementService.movements(account.getId(), null, null, 0, 50);
    }

    private TotalsDto totals(Bank account) {
        return (TotalsDto) movements(account).getMetadata().get("totals");
    }
}
