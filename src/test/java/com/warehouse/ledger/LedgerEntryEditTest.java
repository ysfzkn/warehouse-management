package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.LedgerEntryMapper;
import com.warehouse.service.ledger.LedgerEntryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_DEPOSIT;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.EXPENSE;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_RECEIVABLE;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.LEDGER_ALREADY_SETTLED;
import static com.warehouse.exception.ErrorCode.LEDGER_CASH_NEGATIVE;
import static com.warehouse.exception.ErrorCode.LEDGER_DAY_LOCKED;
import static com.warehouse.exception.ErrorCode.LEDGER_STALE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Düzeltme ve iptal, girişte tutulan kuralların arka kapısı olabilir: kilitli güne dokunmak,
 * kasayı eksiye düşürmek, başkasının kaydını iz bırakmadan değiştirmek. Kayıt silinmez; her
 * değişikliğin öncesi ve sonrası geçmişte kalır.
 */
class LedgerEntryEditTest extends LedgerTestBase {

    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private LedgerEntryMapper entryMapper;
    @Autowired
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private DayClosingRepository dayClosingRepository;
    @Autowired
    private BankRepository bankRepository;
    @Autowired
    private ExpenseCategoryRepository categoryRepository;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private CashRegister subeKasa;
    private Bank bank;
    private ExpenseCategory category;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, BigDecimal.ZERO);
        subeKasa = register(sube, BigDecimal.ZERO);
        bank = bank("Deneme Bankası");
        category = category("Deneme gideri");
        login("admin", "ADMIN");
    }

    @Test
    void editWritesBeforeAndAfter() {
        LedgerRequests request = cashSale("100");
        LedgerEntryDto created = create(request);
        login("mudur", "FINANCE");
        grant("mudur", merkez, MANAGE);

        LedgerEntryDto updated = update(created, request.amount("150"));

        assertThat(updated.amount()).isEqualByComparingTo("150");
        assertThat(updated.version()).isGreaterThan(created.version());
        assertThat(updated.createdBy()).isEqualTo("admin");
        assertThat(entryService.history(created.id())).singleElement().satisfies(change -> {
            assertThat(change.action()).isEqualTo("UPDATE");
            assertThat(change.changedBy()).isEqualTo("mudur");
            assertThat(change.before().get("amount").decimalValue().toPlainString()).isEqualTo("100.00");
            assertThat(change.after().get("amount").decimalValue().toPlainString()).isEqualTo("150.00");
        });
    }

    @Test
    void savingWithoutAChangeWritesNoHistory() {
        LedgerRequests request = cashSale("100");
        LedgerEntryDto created = create(request);

        LedgerEntryDto saved = update(created, request.amount("100.00"));

        assertThat(saved.version()).isEqualTo(created.version());
        assertThat(entryService.history(created.id())).isEmpty();
    }

    @Test
    void cancelRequiresReasonAndKeepsRow() {
        LedgerEntryDto created = create(cashSale("100"));

        assertRejected(() -> cancel(created, "  "), REQUIRED_FIELD_MISSING);
        assertRejected(() -> cancel(created, "x".repeat(301)), INVALID_VALUE);
        LedgerEntryDto cancelled = cancel(created, " Yanlış girildi ");

        assertThat(cancelled.cancelledBy()).isEqualTo("admin");
        assertThat(cancelled.cancelReason()).isEqualTo("Yanlış girildi");
        assertThat(cancelled.editable()).isFalse();
        assertThat(ledgerEntryRepository.findById(created.id())).isPresent();
        assertThat(balance(kasa)).isEqualByComparingTo("0");
        assertThat(entryService.history(created.id())).singleElement().satisfies(change -> {
            assertThat(change.action()).isEqualTo("CANCEL");
            assertThat(change.reason()).isEqualTo("Yanlış girildi");
            assertThat(change.before().get("amount").decimalValue()).isEqualByComparingTo("100");
            assertThat(change.after()).isNull();
        });
    }

    @Test
    void cancellingTwiceGivesTheLockReasonAndOneHistoryRow() {
        LedgerEntryDto created = create(cashSale("100"));
        cancel(created, "İlk");

        assertThatThrownBy(() -> cancel(created, "İkinci"))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(INVALID_VALUE))
                .hasMessage("Bu kayıt silinmiş.");
        assertThat(entryService.history(created.id())).hasSize(1);
    }

    @Test
    void recorderEditsOnlyOwnEntryOfToday() {
        grant("kayitci", merkez, RECORD);
        LedgerEntryDto others = create(cashSale("100"));
        login("kayitci", "FINANCE");
        LedgerRequests own = cashSale("100");
        LedgerEntryDto ownToday = create(own);
        LedgerEntry ownYesterday = stored(SALE, kasa, YESTERDAY, "kayitci");

        assertThat(ownToday.editable()).isTrue();
        assertThat(ownToday.lockReason()).isNull();
        assertRejected(() -> update(others, cashSale("150")), UNAUTHORIZED_ACTION);
        assertRejected(() -> cancel(others, "Yanlış"), UNAUTHORIZED_ACTION);
        assertRejected(() -> cancel(ownYesterday, "Yanlış"), UNAUTHORIZED_ACTION);
        assertThat(entryMapper.toDto(ownYesterday).lockReason()).isEqualTo("Bu kaydı düzeltme yetkiniz yok.");
        assertThat(update(ownToday, own.amount("150")).amount()).isEqualByComparingTo("150");
    }

    @Test
    void recorderCannotMoveOwnEntryToAnotherDay() {
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");
        LedgerRequests request = cashSale("100");
        LedgerEntryDto created = create(request);

        assertRejected(() -> update(created, request.on(YESTERDAY)), UNAUTHORIZED_ACTION);
    }

    @Test
    void managerEditsAnyonesUnlockedEntry() {
        LedgerEntry old = stored(SALE, kasa, TODAY.minusDays(10), "baskasi");
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");

        assertThat(entryMapper.toDto(old).editable()).isTrue();
        assertThat(cancel(old, "Mükerrer").cancelledBy()).isEqualTo("mudur");
    }

    @Test
    void staleVersionIsRejected() {
        LedgerRequests request = cashSale("100");
        LedgerEntryDto created = create(request);
        update(created, request.amount("150"));

        assertThatThrownBy(() -> update(created, request.amount("175")))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(LEDGER_STALE))
                .hasMessage("Bu kayıt siz açtıktan sonra değişti. Yenileyip tekrar deneyin.");
        assertRejected(() -> cancel(created, "Yanlış"), LEDGER_STALE);
    }

    @Test
    void typeCannotChange() {
        LedgerEntryDto created = create(cashSale("100"));

        assertRejected(() -> update(created, entry(CASH_IN, kasa).description("Para üstü")), INVALID_VALUE);
    }

    @Test
    void editKeepsTheRulesOfEntry() {
        LedgerEntryDto created = create(cashSale("100"));

        assertRejected(() -> update(created, cashSale("0")), INVALID_VALUE);
        assertRejected(() -> update(created, cashSale("1.005")), INVALID_VALUE);
        assertRejected(() -> update(created, entry(SALE, kasa).method(CARD)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> update(created, cashSale("100").on(TODAY.plusDays(1))), INVALID_VALUE);
        assertRejected(() -> update(created, cashSale("100").on(LocalDate.of(2026, 11, 30))), INVALID_VALUE);
        assertRejected(() -> update(-1L, 0L, cashSale("100")), RESOURCE_NOT_FOUND);
    }

    @Test
    void onlyAManagerMovesAnEntryOntoAClosedDay() {
        grant("kayitci", merkez, RECORD);
        grant("kayitci", sube, RECORD);
        login("kayitci", "FINANCE");
        LedgerEntryDto created = create(cashSale("100"));
        closing(subeKasa, TODAY);

        assertRejected(() -> update(created, entry(SALE, subeKasa).method(CASH)), LEDGER_DAY_LOCKED);
        login("admin", "ADMIN");
        assertThat(update(created, entry(SALE, subeKasa).method(CASH)).registerId()).isEqualTo(subeKasa.getId());
    }

    @Test
    void movingEntryOutOfARegisterThatNeedsItIsRejected() {
        LedgerRequests cashIn = entry(CASH_IN, kasa).description("Para üstü").amount("500");
        LedgerEntryDto created = create(cashIn);
        create(entry(CASH_OUT, kasa).description("Patron aldı").amount("400"));
        create(entry(CASH_IN, subeKasa).description("Para üstü").amount("500"));

        assertRejected(() -> update(created,
                entry(CASH_IN, subeKasa).description("Para üstü").amount("500")), LEDGER_CASH_NEGATIVE);
    }

    @Test
    void movingEntryIntoARegisterThatCannotPayIsRejected() {
        create(entry(CASH_IN, kasa).description("Para üstü").amount("500"));
        LedgerEntryDto created = create(entry(CASH_OUT, kasa).description("Patron aldı").amount("400"));

        assertRejected(() -> update(created,
                entry(CASH_OUT, subeKasa).description("Patron aldı").amount("400")), LEDGER_CASH_NEGATIVE);
    }

    @Test
    void movingAnEntryLaterChecksFromTheOldDay() {
        LedgerRequests cashIn = entry(CASH_IN, kasa).description("Para üstü").amount("500").on(TODAY.minusDays(5));
        LedgerEntryDto created = create(cashIn);
        create(entry(CASH_OUT, kasa).description("Patron aldı").amount("400").on(TODAY.minusDays(3)));

        assertRejected(() -> update(created, cashIn.on(TODAY)), LEDGER_CASH_NEGATIVE);
    }

    /** Aktarımda girdiği kasa da azalabilir: tutar küçülünce ya da aktarım iptal edilince. */
    @Test
    void shrinkingATransferCannotOverdrawTheReceivingRegister() {
        LedgerRequests transfer = fundedTransfer();
        LedgerEntryDto created = create(transfer);
        create(entry(CASH_OUT, subeKasa).description("Patron aldı").amount("400"));

        assertRejected(() -> update(created, transfer.amount("300")), LEDGER_CASH_NEGATIVE);
    }

    @Test
    void cancellingATransferCannotOverdrawTheReceivingRegister() {
        LedgerEntryDto created = create(fundedTransfer());
        create(entry(CASH_OUT, subeKasa).description("Patron aldı").amount("400"));

        assertRejected(() -> cancel(created, "Yanlış"), LEDGER_CASH_NEGATIVE);
    }

    @Test
    void cancellingSaleThatFundedADepositIsRejected() {
        LedgerEntryDto sale = create(cashSale("500"));
        create(entry(BANK_DEPOSIT, kasa).bank(bank.getId()).amount("300"));

        assertRejected(() -> cancel(sale, "Yanlış"), LEDGER_CASH_NEGATIVE);
    }

    @Test
    void entryWithDeactivatedBankOrCategoryCanStillBeSaved() {
        LedgerRequests request = entry(EXPENSE, kasa).method(CARD).bank(bank.getId()).category(category.getId());
        LedgerEntryDto created = create(request);
        Bank otherBank = bank("Kapanan Banka");
        ExpenseCategory otherCategory = category("Kapanan gider");
        deactivate(bank, otherBank);
        deactivate(category, otherCategory);

        LedgerEntryDto saved = update(created, request.amount("150"));

        assertThat(saved.bankId()).isEqualTo(bank.getId());
        assertThat(saved.categoryId()).isEqualTo(category.getId());
        assertRejected(() -> update(saved, request.bank(otherBank.getId())), INVALID_VALUE);
        assertRejected(() -> update(saved, request.bank(bank.getId()).category(otherCategory.getId())),
                INVALID_VALUE);
    }

    @Test
    void entryOfADeactivatedRegisterAndBranchCanStillBeSaved() {
        LedgerRequests request = entry(SALE, kasa).method(CARD).bank(bank.getId());
        LedgerEntryDto created = create(request);
        kasa.setActive(false);
        cashRegisterRepository.saveAndFlush(kasa);
        merkez.setActive(false);
        branchRepository.saveAndFlush(merkez);

        assertThat(update(created, request.amount("150")).amount()).isEqualByComparingTo("150");
    }

    @Test
    void entryCannotMoveToAnInactiveRegisterOrBranch() {
        LedgerEntryDto created = create(cashSale("100"));
        subeKasa.setActive(false);
        cashRegisterRepository.saveAndFlush(subeKasa);
        CashRegister depo = register(branch("Depo mağazası"), BigDecimal.ZERO);
        depo.getBranch().setActive(false);
        branchRepository.saveAndFlush(depo.getBranch());

        assertRejected(() -> update(created, entry(SALE, subeKasa).method(CASH)), INVALID_VALUE);
        assertRejected(() -> update(created, entry(SALE, depo).method(CASH)), INVALID_VALUE);
    }

    @Test
    void movingBetweenBranchesNeedsRightsOnBoth() {
        BranchGrant onSube = grant("kayitci", sube, VIEW);
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");
        LedgerEntryDto created = create(cashSale("100"));
        LedgerRequests moved = entry(SALE, subeKasa).method(CASH);

        assertRejected(() -> update(created, moved), UNAUTHORIZED_ACTION);
        branchGrantRepository.delete(onSube);
        assertRejected(() -> update(created, moved), RESOURCE_NOT_FOUND);
        grant("kayitci", sube, RECORD);
        assertThat(update(created, moved).branchId()).isEqualTo(sube.getId());
    }

    /** Aktarımın yalnızca bir yanını gören, kaydı değiştiremez ve öbür kasanın adını öğrenemez. */
    @Test
    void oneSideOfATransferIsNotEnoughAndTheOtherSideStaysUnnamed() {
        create(entry(CASH_IN, kasa).description("Para üstü").amount("500"));
        BranchGrant onSube = grant("mudur", sube, MANAGE);
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");
        LedgerRequests transfer = entry(REGISTER_TRANSFER, kasa).counter(subeKasa.getId());
        LedgerEntryDto created = create(transfer);
        update(created, transfer.amount("200"));
        branchGrantRepository.delete(onSube);

        LedgerEntryDto seen = create(transfer);

        assertThat(seen.registerName()).isEqualTo(kasa.getName());
        assertThat(seen.counterRegisterName()).isEqualTo("Başka mağaza");
        assertThat(seen.editable()).isFalse();
        assertThat(seen.lockReason()).isEqualTo("Bu kaydı düzeltme yetkiniz yok.");
        assertRejected(() -> cancel(seen, "Yanlış"), UNAUTHORIZED_ACTION);
        assertThatThrownBy(() -> update(seen, transfer.amount("250")))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(UNAUTHORIZED_ACTION))
                .hasMessage("Bu kaydı düzeltme yetkiniz yok.");
        CashRegister hidden = register(branch("Depo mağazası"), BigDecimal.ZERO);
        assertRejected(() -> update(seen, transfer.counter(hidden.getId())), RESOURCE_NOT_FOUND);
        assertThat(entryService.history(created.id())).singleElement().satisfies(change -> {
            assertThat(change.before().get("registerName").asText()).isEqualTo(kasa.getName());
            assertThat(change.before().get("counterRegisterName").asText()).isEqualTo("Başka mağaza");
            assertThat(change.after().get("counterRegisterName").asText()).isEqualTo("Başka mağaza");
        });
    }

    @Test
    void aViewerOfOnlyTheReceivingSideSeesTheSourceUnnamed() {
        create(entry(CASH_IN, kasa).description("Para üstü").amount("500"));
        LedgerRequests transfer = entry(REGISTER_TRANSFER, kasa).counter(subeKasa.getId());
        LedgerEntryDto created = create(transfer);
        update(created, transfer.amount("200"));
        grant("sube-izleyen", sube, VIEW);
        login("sube-izleyen", "FINANCE");

        assertThat(entryService.history(created.id())).singleElement().satisfies(change -> {
            assertThat(change.after().get("registerName").asText()).isEqualTo("Başka mağaza");
            assertThat(change.after().get("counterRegisterName").asText()).isEqualTo(subeKasa.getName());
        });
    }

    @Test
    void historyOfAnInvisibleEntryLooksMissing() {
        LedgerEntryDto sale = create(cashSale("100"));
        LedgerEntryDto receivable = create(LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId()));
        grant("baska", sube, MANAGE);
        login("baska", "FINANCE");

        assertRejected(() -> entryService.history(sale.id()), RESOURCE_NOT_FOUND);
        assertRejected(() -> entryService.history(receivable.id()), RESOURCE_NOT_FOUND);
        assertRejected(() -> update(sale, entry(SALE, subeKasa).method(CASH)), RESOURCE_NOT_FOUND);
        assertRejected(() -> cancel(sale, "Yanlış"), RESOURCE_NOT_FOUND);
        assertRejected(() -> cancel(receivable, "Yanlış"), RESOURCE_NOT_FOUND);
    }

    /** Sürüm yanlış diye "değişmiş" demek, görünmeyen kasanın var olduğunu söylerdi. */
    @Test
    void hiddenRequestedRegisterLooksMissingEvenWithAWrongVersion() {
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");
        LedgerEntryDto created = create(cashSale("100"));
        Long wrong = created.version() + 1;

        assertRejected(() -> update(created.id(), wrong, entry(SALE, subeKasa).method(CASH)), RESOURCE_NOT_FOUND);
        assertRejected(() -> update(created.id(), wrong,
                entry(REGISTER_TRANSFER, kasa).counter(subeKasa.getId())), RESOURCE_NOT_FOUND);
    }

    @Test
    void adminEditsAndCancelsAnOpeningReceivable() {
        LedgerRequests request = LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId());
        LedgerEntryDto created = create(request);

        LedgerEntryDto updated = update(created, request.amount("150"));

        assertThat(updated.editable()).isTrue();
        assertThat(cancel(updated, "Yanlış").cancelledBy()).isEqualTo("admin");
    }

    @Test
    void settledSaleCannotBeChanged() {
        LedgerRequests request = entry(SALE, kasa).method(CARD).bank(bank.getId());
        LedgerEntryDto created = create(request);
        LedgerEntry sale = ledgerEntryRepository.findById(created.id()).orElseThrow();
        sale.setSettlement(stored(LedgerEntryType.BANK_SETTLEMENT, null, TODAY, "admin"));
        ledgerEntryRepository.saveAndFlush(sale);

        assertThat(entryMapper.toDto(sale).lockReason())
                .isEqualTo("Bu satışın parası bankadan yatmış. Önce banka ödemesini geri alın.");
        assertRejected(() -> cancel(sale, "Yanlış"), LEDGER_ALREADY_SETTLED);
        assertRejected(() -> update(sale.getId(), sale.getVersion(), request), LEDGER_ALREADY_SETTLED);
    }

    @Test
    void entryOfAClosedDayIsChangedOnlyByAManager() {
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");
        LedgerRequests request = cashSale("100");
        LedgerEntryDto created = create(request);
        closing(kasa, TODAY);

        assertThat(create(request)).satisfies(seen -> {
            assertThat(seen.editable()).isFalse();
            assertThat(seen.lockReason())
                    .isEqualTo("Bu kasanın günü kapalı. Kaydı mağazayı yöneten kişi değiştirebilir.");
        });
        assertRejected(() -> update(created, request.amount("150")), LEDGER_DAY_LOCKED);
        assertRejected(() -> cancel(created, "Yanlış"), LEDGER_DAY_LOCKED);
    }

    @Test
    void transferIsLockedByTheClosingOfEitherRegister() {
        grant("kayitci", merkez, RECORD);
        grant("kayitci", sube, RECORD);
        login("kayitci", "FINANCE");
        LedgerEntryDto created = create(fundedTransfer());
        closing(subeKasa, TODAY);

        assertRejected(() -> cancel(created, "Yanlış"), LEDGER_DAY_LOCKED);
    }

    /** Eskiden kasayla girilmiş kart satışı: kasanın kapanışı onu kilitlemez, düzeltilince kasası kalkar. */
    @Test
    void anOldCardSaleIsFreeOfTheRegisterItWasEnteredWith() {
        LedgerEntry old = stored(SALE, kasa, TODAY, "kayitci");
        old.setMethod(CARD);
        old.setBank(bank);
        ledgerEntryRepository.saveAndFlush(old);
        closing(kasa, TODAY);
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");

        assertThat(entryMapper.toDto(old)).satisfies(seen -> {
            assertThat(seen.registerId()).isNull();
            assertThat(seen.branchId()).isEqualTo(merkez.getId());
            assertThat(seen.editable()).isTrue();
        });
        update(old.getId(), old.getVersion(),
                LedgerRequests.of(SALE).method(CARD).bank(bank.getId()).branch(merkez.getId()).amount("75"));

        assertThat(ledgerEntryRepository.findById(old.getId()).orElseThrow()).satisfies(saved -> {
            assertThat(saved.getRegister()).isNull();
            assertThat(saved.getBranch().getId()).isEqualTo(merkez.getId());
        });
    }

    @Test
    void anOldCardSaleCannotBecomeCashInItsInactiveRegister() {
        LedgerEntry old = stored(SALE, kasa, TODAY, "admin");
        old.setMethod(CARD);
        old.setBank(bank);
        kasa.setActive(false);
        ledgerEntryRepository.saveAndFlush(old);

        assertRejected(() -> update(old.getId(), old.getVersion(), cashSale("100")), INVALID_VALUE);
    }

    @ParameterizedTest
    @CsvSource({"SALE,CARD", "EXPENSE,TRANSFER", "EXPENSE,BANK"})
    void anOldBankPaymentIsNotTheFirstDayOfItsRegister(LedgerEntryType type, LedgerPaymentMethod method) {
        LedgerEntry old = stored(type, kasa, YESTERDAY, "admin");
        old.setMethod(method);
        old.setBank(bank);
        ledgerEntryRepository.saveAndFlush(old);
        assertThat(ledgerEntryRepository.findFirstDateOfRegister(kasa.getId())).isEmpty();

        create(cashSale("100"));

        assertThat(ledgerEntryRepository.findFirstDateOfRegister(kasa.getId())).contains(TODAY);
    }

    /** Banka ödemesi ve kasa farkı kendi ekranlarından yönetilir. */
    @ParameterizedTest
    @EnumSource(value = LedgerEntryType.class, names = {"BANK_SETTLEMENT", "COUNT_SURPLUS", "COUNT_SHORTAGE"})
    void systemEntriesCannotBeChangedHere(LedgerEntryType type) {
        LedgerEntry system = stored(type, type == LedgerEntryType.BANK_SETTLEMENT ? null : kasa, TODAY, "admin");

        assertThat(entryMapper.toDto(system).lockReason()).isEqualTo("Bu kayıt buradan değiştirilemez.");
        assertRejected(() -> cancel(system, "Yanlış"), INVALID_VALUE);
        assertRejected(() -> update(system.getId(), system.getVersion(), cashSale("100")), INVALID_VALUE);
    }

    private LedgerRequests entry(LedgerEntryType type, CashRegister register) {
        return LedgerRequests.of(type).register(register.getId());
    }

    private LedgerRequests cashSale(String amount) {
        return entry(SALE, kasa).method(CASH).amount(amount);
    }

    /** Merkez kasasına 500 koyar; şube kasasına 400 aktaracak isteği döndürür. */
    private LedgerRequests fundedTransfer() {
        create(entry(CASH_IN, kasa).description("Para üstü").amount("500"));
        return entry(REGISTER_TRANSFER, kasa).counter(subeKasa.getId()).amount("400");
    }

    private LedgerEntryDto create(LedgerRequests request) {
        return entryService.create(request.build());
    }

    private LedgerEntryDto update(LedgerEntryDto entry, LedgerRequests request) {
        return update(entry.id(), entry.version(), request);
    }

    private LedgerEntryDto update(Long id, Long version, LedgerRequests request) {
        return entryService.update(id, request.version(version).build());
    }

    private LedgerEntryDto cancel(LedgerEntryDto entry, String reason) {
        return entryService.cancel(entry.id(), new CancelRequest(reason, entry.version()));
    }

    private LedgerEntryDto cancel(LedgerEntry entry, String reason) {
        return entryService.cancel(entry.getId(), new CancelRequest(reason, entry.getVersion()));
    }

    private BigDecimal balance(CashRegister register) {
        return cashBalanceService.balance(register.getId(), TODAY);
    }

    private LedgerEntry stored(LedgerEntryType type, CashRegister register, LocalDate date, String createdBy) {
        LedgerEntry entry = new LedgerEntry();
        entry.setType(type);
        entry.setMethod(type == SALE ? CASH : null);
        entry.setEntryDate(date);
        entry.setAmount(new BigDecimal("100.00"));
        entry.setRegister(register);
        entry.setCreatedBy(createdBy);
        entry.setCreatedAt(date.atTime(12, 0));
        return ledgerEntryRepository.saveAndFlush(entry);
    }

    private void closing(CashRegister register, LocalDate date) {
        DayClosing closing = new DayClosing();
        closing.setRegister(register);
        closing.setClosingDate(date);
        closing.setExpected(BigDecimal.ZERO);
        closing.setCounted(BigDecimal.ZERO);
        closing.setClosedBy("admin");
        closing.setClosedAt(date.atTime(20, 0));
        dayClosingRepository.saveAndFlush(closing);
    }

    private Bank bank(String name) {
        Bank created = new Bank();
        created.setName(name);
        return bankRepository.save(created);
    }

    private ExpenseCategory category(String name) {
        ExpenseCategory created = new ExpenseCategory();
        created.setName(name);
        return categoryRepository.save(created);
    }

    private void deactivate(Bank... banks) {
        for (Bank item : banks) {
            item.setActive(false);
            bankRepository.saveAndFlush(item);
        }
    }

    private void deactivate(ExpenseCategory... categories) {
        for (ExpenseCategory item : categories) {
            item.setActive(false);
            categoryRepository.saveAndFlush(item);
        }
    }
}
