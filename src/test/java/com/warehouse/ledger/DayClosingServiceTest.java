package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingDto;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerEntryService;
import com.warehouse.service.ledger.LedgerHistoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_DEPOSIT;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.COUNT_SHORTAGE;
import static com.warehouse.enums.ledger.LedgerEntryType.COUNT_SURPLUS;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.LEDGER_CASH_NEGATIVE;
import static com.warehouse.exception.ErrorCode.LEDGER_DAY_LOCKED;
import static com.warehouse.exception.ErrorCode.LEDGER_STALE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Gün kapatma, sayılan nakdi deftere bağlar ve o güne kadar olan kayıtları dondurur. Yanlış bir
 * kapanış ya da geri açma, kilitli bir günün bakiyesini sessizce değiştirebilir veya kasayı
 * eksiye düşürebilir.
 */
class DayClosingServiceTest extends LedgerTestBase {

    private static final LocalDate YESTERDAY = TODAY.minusDays(1);
    private static final LocalDate TWO_DAYS_AGO = TODAY.minusDays(2);
    private static final LocalDate OPENING_DAY = LocalDate.of(2026, 12, 1);

    @Autowired
    private DayClosingService closingService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private LedgerHistoryService historyService;
    @Autowired
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private DayClosingRepository dayClosingRepository;
    @Autowired
    private BankRepository bankRepository;

    private Branch merkez;
    private CashRegister kasa;
    private CashRegister subeKasa;
    private Bank bank;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        kasa = register(merkez, new BigDecimal("1000.00"));
        subeKasa = register(branch("Şube"), new BigDecimal("1000.00"));
        bank = new Bank();
        bank.setName("Sayım Bankası");
        bankRepository.save(bank);
        login("admin", "ADMIN");
    }

    @Test
    void shortageCarriesIntoNextDay() {
        DayClosingDto closed = close(kasa, YESTERDAY, "950", "1000");

        assertThat(closed.expected()).isEqualByComparingTo("1000");
        assertThat(closed.counted()).isEqualByComparingTo("950");
        assertThat(closed.difference().toPlainString()).isEqualTo("-50.00");
        assertThat(closed.closedBy()).isEqualTo("admin");
        assertThat(closed.closedAt()).isEqualTo(TODAY.atTime(12, 0));
        assertThat(balance(TODAY)).isEqualByComparingTo("950");
        assertThat(differences()).singleElement().satisfies(entry -> {
            assertThat(entry.getType()).isEqualTo(COUNT_SHORTAGE);
            assertThat(entry.getAmount()).isEqualByComparingTo("50");
            assertThat(entry.getEntryDate()).isEqualTo(YESTERDAY);
            assertThat(entry.getRegister().getId()).isEqualTo(kasa.getId());
            assertThat(entry.getClosing().getId()).isEqualTo(closed.id());
            assertThat(entry.getCreatedBy()).isEqualTo("admin");
            assertThat(entry.getCreatedAt()).isEqualTo(TODAY.atTime(12, 0));
            assertThat(entry.getDescription()).isEqualTo("Gün sonu sayımında kasa açığı");
            assertThat(entry.getSearchText()).contains("kasa", "admin");
        });
    }

    @Test
    void surplusIsRecorded() {
        DayClosingDto closed = close(kasa, TODAY, "1200", "1000");

        assertThat(closed.difference()).isEqualByComparingTo("200");
        assertThat(balance(TODAY)).isEqualByComparingTo("1200");
        assertThat(differences()).singleElement().satisfies(entry -> {
            assertThat(entry.getType()).isEqualTo(COUNT_SURPLUS);
            assertThat(entry.getAmount()).isEqualByComparingTo("200");
            assertThat(entry.getDescription()).isEqualTo("Gün sonu sayımında kasa fazlası");
        });
    }

    /** Tarayıcı 1000.00'ı 1000 olarak geri gönderir; ölçek farkı "değişmiş" sayılmamalı. */
    @Test
    void exactCountCreatesNoDifferenceEntry() {
        DayClosingDto closed = close(kasa, TODAY, "1000.0", "1000");

        assertThat(closed.difference()).isEqualByComparingTo("0");
        assertThat(differences()).isEmpty();
    }

    @Test
    void closingLocksThatDayAndEarlier() {
        LedgerRequests request = cashIn(TWO_DAYS_AGO);
        LedgerEntryDto earlier = create(request);
        LedgerEntryDto sameDay = create(cashIn(YESTERDAY));
        close(kasa, YESTERDAY, "1200", "1200");

        assertRejected(() -> create(cashIn(TWO_DAYS_AGO)), LEDGER_DAY_LOCKED);
        assertRejected(() -> create(cashIn(YESTERDAY)), LEDGER_DAY_LOCKED);
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");
        assertRejected(() -> entryService.update(earlier.id(),
                request.amount("150").version(earlier.version()).build()), LEDGER_DAY_LOCKED);
        assertRejected(() -> entryService.cancel(sameDay.id(), new CancelRequest("Yanlış", sameDay.version())),
                LEDGER_DAY_LOCKED);
        assertThat(create(cashIn(TODAY)).editable()).isTrue();
    }

    /** Sayılan nakit gerçektir: kapalı günün kaydı değişince bakiye değil, gün sonu farkı değişir. */
    @Test
    void changingAnEntryOfAClosedDayRecalculatesTheDifference() {
        LedgerRequests request = cashIn(YESTERDAY);
        LedgerEntryDto entry = create(request);
        DayClosingDto closed = close(kasa, YESTERDAY, "1100", "1100");
        assertThat(entryService.history(entry.id())).isEmpty();

        LedgerEntryDto updated = entryService.update(entry.id(),
                request.amount("150").version(entry.version()).build());

        assertThat(updated.dayClosed()).isTrue();
        assertThat(updated.editable()).isTrue();
        assertClosing(closed, "1150", "1100");
        assertThat(balance(YESTERDAY)).isEqualByComparingTo("1100");
        assertThat(validDifferences()).singleElement().satisfies(difference -> {
            assertThat(difference.getType()).isEqualTo(COUNT_SHORTAGE);
            assertThat(difference.getAmount()).isEqualByComparingTo("50");
            assertThat(difference.getEntryDate()).isEqualTo(YESTERDAY);
        });

        entryService.cancel(entry.id(), new CancelRequest("Yanlış", updated.version()));

        assertClosing(closed, "1000", "1100");
        assertThat(balance(TODAY)).isEqualByComparingTo("1100");
        assertThat(validDifferences()).singleElement().satisfies(difference -> {
            assertThat(difference.getType()).isEqualTo(COUNT_SURPLUS);
            assertThat(difference.getAmount()).isEqualByComparingTo("100");
        });
        assertThat(historyService.list(LedgerHistoryService.CLOSING, closed.id()))
                .extracting(LedgerHistoryDto::action).containsExactly("CLOSE", "UPDATE", "UPDATE");
    }

    /** İlk sayım eski değişikliği karşılar; ondan sonraki günlerin farkı aynı kalır. */
    @Test
    void laterClosingsKeepTheirDifference() {
        LedgerRequests request = cashIn(TWO_DAYS_AGO);
        LedgerEntryDto entry = create(request);
        DayClosingDto first = close(kasa, TWO_DAYS_AGO, "1100", "1100");
        DayClosingDto second = close(kasa, YESTERDAY, "1080", "1100");

        entryService.update(entry.id(), request.amount("90").version(entry.version()).build());

        assertClosing(first, "1090", "1100");
        assertClosing(second, "1100", "1080");
        assertThat(balance(TODAY)).isEqualByComparingTo("1080");
    }

    @Test
    void movingAnEntryBetweenClosedDaysRecalculatesBoth() {
        LedgerRequests request = cashIn(TWO_DAYS_AGO);
        LedgerEntryDto entry = create(request);
        DayClosingDto first = close(kasa, TWO_DAYS_AGO, "1100", "1100");
        DayClosingDto second = close(kasa, YESTERDAY, "1100", "1100");

        entryService.update(entry.id(), request.on(YESTERDAY).version(entry.version()).build());

        assertClosing(first, "1000", "1100");
        assertClosing(second, "1200", "1100");
        assertThat(balance(TODAY)).isEqualByComparingTo("1100");
    }

    @Test
    void aCardEntryIsAddedToAClosedDayAndLeavesTheCountAlone() {
        DayClosingDto closed = close(kasa, TODAY, "1000", "1000");

        LedgerEntryDto sale = create(LedgerRequests.of(SALE).method(CARD).bank(bank.getId()).branch(merkez.getId()));

        assertThat(sale.registerId()).isNull();
        assertThat(sale.branchId()).isEqualTo(merkez.getId());
        assertThat(sale.dayClosed()).isFalse();
        assertThat(sale.editable()).isTrue();
        assertClosing(closed, "1000", "1000");
        assertThat(validDifferences()).isEmpty();
    }

    @Test
    void transferIsBlockedWhenEitherRegisterIsLocked() {
        close(subeKasa, TODAY, "1000", "1000");

        assertRejected(() -> create(transfer(kasa, subeKasa)), LEDGER_DAY_LOCKED);
        assertRejected(() -> create(transfer(subeKasa, kasa)), LEDGER_DAY_LOCKED);
    }

    @Test
    void cannotCloseOnOrBeforeLatestClosingOrInFuture() {
        close(kasa, YESTERDAY, "1000", "1000");

        assertRejected(() -> close(kasa, YESTERDAY, "1000", "1000"), LEDGER_DAY_LOCKED);
        assertRejected(() -> close(kasa, TWO_DAYS_AGO, "1000", "1000"), LEDGER_DAY_LOCKED);
        assertRejected(() -> close(kasa, TODAY.plusDays(1), "1000", "1000"), INVALID_VALUE);
    }

    @Test
    void cannotCloseBeforeTheRegisterWasOpened() {
        assertRejected(() -> close(kasa, OPENING_DAY.minusDays(1), "900", "1000"), INVALID_VALUE);

        assertThat(close(kasa, OPENING_DAY, "1000", "1000").date()).isEqualTo(OPENING_DAY);
    }

    @Test
    void countedMustBeAStorableAmountThatIsNotNegative() {
        assertRejected(() -> close(kasa, TODAY, "-1", "1000"), INVALID_VALUE);
        assertRejected(() -> close(kasa, TODAY, "10.005", "1000"), INVALID_VALUE);
        assertRejected(() -> close(kasa, TODAY, null, "1000"), REQUIRED_FIELD_MISSING);
    }

    @Test
    void anEmptyDrawerCanBeCounted() {
        CashRegister small = register(branch("Büfe"), new BigDecimal("50.00"));

        DayClosingDto closed = close(small, TODAY, "0", "50");

        assertThat(closed.difference()).isEqualByComparingTo("-50");
        assertThat(differences()).singleElement()
                .satisfies(entry -> assertThat(entry.getType()).isEqualTo(COUNT_SHORTAGE));
    }

    @Test
    void changedExpectedAmountIsRejected() {
        assertThatThrownBy(() -> close(kasa, TODAY, "950", "900"))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(LEDGER_STALE))
                .hasMessage("Kasada olması gereken tutar siz sayarken değişti. Yenileyip tekrar deneyin.");
        assertRejected(() -> close(kasa, TODAY, "950", null), REQUIRED_FIELD_MISSING);
        assertThat(differences()).isEmpty();
    }

    @Test
    void registerAndDateAreRequired() {
        assertRejected(() -> closingService.close(new DayClosingRequest(null, TODAY, BigDecimal.TEN,
                BigDecimal.TEN)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> close(kasa, null, "1000", "1000"), REQUIRED_FIELD_MISSING);
        assertRejected(() -> closingService.close(new DayClosingRequest(-1L, TODAY, BigDecimal.TEN,
                BigDecimal.TEN)), RESOURCE_NOT_FOUND);
    }

    /** Pasif kasada sayım fazlası, hiçbir hareketle çıkarılamayacak nakit bırakırdı. */
    @Test
    void inactiveRegisterOrBranchCannotBeClosed() {
        kasa.setActive(false);
        cashRegisterRepository.saveAndFlush(kasa);
        subeKasa.getBranch().setActive(false);
        branchRepository.saveAndFlush(subeKasa.getBranch());

        assertRejected(() -> close(kasa, TODAY, "1200", "1000"), INVALID_VALUE);
        assertRejected(() -> close(subeKasa, TODAY, "1200", "1000"), INVALID_VALUE);
    }

    @Test
    void closingOldDayWithShortageChecksLaterDays() {
        create(deposit(YESTERDAY, "1000"));

        assertThatThrownBy(() -> close(kasa, TWO_DAYS_AGO, "900", "1000"))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(LEDGER_CASH_NEGATIVE))
                .hasMessageContaining("27.12.2026");
    }

    @Test
    void requiresManage() {
        DayClosingDto closed = close(kasa, YESTERDAY, "1000", "1000");
        grant("kayitci", merkez, RECORD);
        login("kayitci", "FINANCE");

        assertRejected(() -> close(kasa, TODAY, "1000", "1000"), UNAUTHORIZED_ACTION);
        assertRejected(() -> reopen(closed.id()), UNAUTHORIZED_ACTION);

        login("yabanci", "FINANCE");
        assertRejected(() -> close(kasa, TODAY, "1000", "1000"), RESOURCE_NOT_FOUND);
        assertRejected(() -> reopen(closed.id()), RESOURCE_NOT_FOUND);

        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");
        assertThat(close(kasa, TODAY, "1000", "1000").reopenable()).isTrue();
        assertRejected(() -> close(subeKasa, TODAY, "1000", "1000"), RESOURCE_NOT_FOUND);
    }

    @Test
    void onlyLatestClosingCanBeReopened() {
        DayClosingDto older = close(kasa, TWO_DAYS_AGO, "1000", "1000");
        DayClosingDto latest = close(kasa, YESTERDAY, "950", "1000");
        Long differenceId = differences().get(0).getId();

        assertRejected(() -> reopen(older.id()), INVALID_VALUE);
        assertRejected(() -> closingService.reopen(latest.id(), new CancelRequest("  ", null)),
                REQUIRED_FIELD_MISSING);
        assertRejected(() -> closingService.reopen(latest.id(), new CancelRequest("x".repeat(301), null)),
                INVALID_VALUE);
        DayClosingDto reopened = closingService.reopen(latest.id(), new CancelRequest(" Yanlış saydım ", null));

        assertThat(reopened.reopenable()).isFalse();
        assertThat(balance(TODAY)).isEqualByComparingTo("1000");
        assertThat(cashBalanceService.lockedThrough(kasa.getId())).contains(TWO_DAYS_AGO);
        assertThat(dayClosingRepository.findById(latest.id()).orElseThrow()).satisfies(closing -> {
            assertThat(closing.getReopenedBy()).isEqualTo("admin");
            assertThat(closing.getReopenedAt()).isEqualTo(TODAY.atTime(12, 0));
            assertThat(closing.getReopenReason()).isEqualTo("Yanlış saydım");
        });
        assertThat(ledgerEntryRepository.findById(differenceId).orElseThrow()).satisfies(entry -> {
            assertThat(entry.getCancelledBy()).isEqualTo("admin");
            assertThat(entry.getCancelledAt()).isEqualTo(TODAY.atTime(12, 0));
            assertThat(entry.getCancelReason()).isEqualTo("Yanlış saydım");
        });
        assertThat(entryService.history(differenceId)).singleElement().satisfies(change -> {
            assertThat(change.action()).isEqualTo("CANCEL");
            assertThat(change.changedBy()).isEqualTo("admin");
            assertThat(change.reason()).isEqualTo("Yanlış saydım");
            assertThat(change.before().get("amount").decimalValue()).isEqualByComparingTo("50");
            assertThat(change.before().get("type").asText()).isEqualTo(COUNT_SHORTAGE.name());
            assertThat(change.after()).isNull();
        });
        assertThat(historyService.list(LedgerHistoryService.CLOSING, latest.id()))
                .filteredOn(change -> !change.action().equals("CLOSE")).singleElement().satisfies(change -> {
                    assertThat(change.action()).isEqualTo("REOPEN");
                    assertThat(change.reason()).isEqualTo("Yanlış saydım");
                    assertThat(change.before().get("counted").decimalValue()).isEqualByComparingTo("950");
                });
    }

    @Test
    void reopeningAnExactCountIsAlsoRecorded() {
        DayClosingDto closed = close(kasa, TODAY, "1000", "1000");

        reopen(closed.id());

        assertThat(historyService.list(LedgerHistoryService.CLOSING, closed.id()))
                .extracting(LedgerHistoryDto::action).containsExactly("CLOSE", "REOPEN");
    }

    @Test
    void aReopenedClosingCannotBeReopenedAgain() {
        DayClosingDto first = close(kasa, YESTERDAY, "1000", "1000");
        reopen(first.id());

        assertRejected(() -> reopen(first.id()), INVALID_VALUE);

        close(kasa, YESTERDAY, "1000", "1000");
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");
        when(clock.now()).thenReturn(TODAY.atTime(15, 0));
        assertRejected(() -> closingService.reopen(first.id(), new CancelRequest("Sonradan", null)),
                INVALID_VALUE);
        assertThat(dayClosingRepository.findById(first.id()).orElseThrow()).satisfies(closing -> {
            assertThat(closing.getReopenedBy()).isEqualTo("admin");
            assertThat(closing.getReopenedAt()).isEqualTo(TODAY.atTime(12, 0));
            assertThat(closing.getReopenReason()).isEqualTo("Tekrar sayılacak");
        });
        assertThat(cashBalanceService.lockedThrough(kasa.getId())).contains(YESTERDAY);
    }

    @Test
    void reopenThatMakesLaterDayNegativeIsRejected() {
        DayClosingDto closed = close(kasa, YESTERDAY, "1200", "1000");
        create(deposit(TODAY, "1200"));

        assertThatThrownBy(() -> reopen(closed.id()))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(LEDGER_CASH_NEGATIVE))
                .hasMessageContaining("28.12.2026");
    }

    @Test
    void anInactiveRegisterCanStillBeReopened() {
        DayClosingDto closed = close(kasa, TODAY, "1000", "1000");
        kasa.setActive(false);
        cashRegisterRepository.saveAndFlush(kasa);

        assertThat(reopen(closed.id()).id()).isEqualTo(closed.id());
    }

    @Test
    void onlyAManagerIsOfferedToReopenTheLatestClosing() {
        DayClosingDto older = close(kasa, TWO_DAYS_AGO, "1000", "1000");
        DayClosingDto latest = close(kasa, YESTERDAY, "1000", "1000");
        grant("mudur", merkez, MANAGE);
        grant("izleyen", merkez, VIEW);

        login("mudur", "FINANCE");
        assertThat(reopenable(latest)).isTrue();
        assertThat(reopenable(older)).isFalse();
        login("izleyen", "FINANCE");
        assertThat(reopenable(latest)).isFalse();

        login("mudur", "FINANCE");
        reopen(latest.id());
        assertThat(reopenable(latest)).isFalse();
    }

    private DayClosingDto close(CashRegister register, LocalDate date, String counted, String expected) {
        return closingService.close(new DayClosingRequest(register.getId(), date, amount(counted),
                amount(expected)));
    }

    private DayClosingDto reopen(Long closingId) {
        return closingService.reopen(closingId, new CancelRequest("Tekrar sayılacak", null));
    }

    private boolean reopenable(DayClosingDto closing) {
        DayClosing stored = dayClosingRepository.findById(closing.id()).orElseThrow();
        return closingService.toDto(stored).reopenable();
    }

    private static BigDecimal amount(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private BigDecimal balance(LocalDate date) {
        return cashBalanceService.balance(kasa.getId(), date);
    }

    private List<LedgerEntry> differences() {
        return ledgerEntryRepository.findAll().stream()
                .filter(entry -> entry.getType() == COUNT_SHORTAGE || entry.getType() == COUNT_SURPLUS)
                .toList();
    }

    private LedgerEntryDto create(LedgerRequests request) {
        return entryService.create(request.build());
    }

    private LedgerRequests cashIn(LocalDate date) {
        return entry(CASH_IN, kasa).description("Para üstü").on(date);
    }

    private LedgerRequests deposit(LocalDate date, String value) {
        return entry(BANK_DEPOSIT, kasa).bank(bank.getId()).amount(value).on(date);
    }

    private static LedgerRequests transfer(CashRegister from, CashRegister to) {
        return entry(REGISTER_TRANSFER, from).counter(to.getId());
    }

    private static LedgerRequests entry(LedgerEntryType type, CashRegister register) {
        return LedgerRequests.of(type).register(register.getId());
    }

    private void assertClosing(DayClosingDto closed, String expected, String counted) {
        assertThat(dayClosingRepository.findById(closed.id()).orElseThrow()).satisfies(closing -> {
            assertThat(closing.getExpected()).isEqualByComparingTo(expected);
            assertThat(closing.getCounted()).isEqualByComparingTo(counted);
        });
    }

    private List<LedgerEntry> validDifferences() {
        return differences().stream().filter(entry -> entry.getCancelledAt() == null).toList();
    }
}
