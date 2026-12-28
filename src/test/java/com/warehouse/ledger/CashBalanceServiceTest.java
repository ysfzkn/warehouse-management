package com.warehouse.ledger;

import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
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
import com.warehouse.service.ledger.LedgerEntryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_DEPOSIT;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.COUNT_SHORTAGE;
import static com.warehouse.enums.ledger.LedgerEntryType.COUNT_SURPLUS;
import static com.warehouse.enums.ledger.LedgerEntryType.EXPENSE;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.TRANSFER;
import static com.warehouse.exception.ErrorCode.LEDGER_CASH_NEGATIVE;
import static com.warehouse.exception.ErrorCode.LEDGER_DAY_LOCKED;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Kasa bakiyesi saklanmaz, hareketlerden hesaplanır. Bir türün yönü ters yazılırsa, kartla
 * satış kasaya sayılırsa ya da geçmişe dönük bir çıkış sonraki bir günü eksiye düşürürse
 * gün sonu sayımı hiçbir zaman tutmaz.
 */
class CashBalanceServiceTest extends LedgerTestBase {

    @Autowired
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private DayClosingRepository dayClosingRepository;
    @Autowired
    private BankRepository bankRepository;
    @Autowired
    private ExpenseCategoryRepository categoryRepository;

    private Branch merkez;
    private CashRegister kasa;
    private Long bankId;
    private Long categoryId;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        kasa = register(merkez, new BigDecimal("1000.00"));
        Bank bank = new Bank();
        bank.setName("Deneme Bankası");
        bankId = bankRepository.save(bank).getId();
        ExpenseCategory category = new ExpenseCategory();
        category.setName("Deneme gideri");
        categoryId = categoryRepository.save(category).getId();
        login("admin", "ADMIN");
    }

    @Test
    void cashExampleFromSpec() {
        create(entry(SALE).method(CASH).amount("500"));
        create(entry(EXPENSE).method(CASH).category(categoryId).amount("200"));
        create(entry(BANK_DEPOSIT).bank(bankId).amount("300"));

        assertThat(balanceToday(kasa)).isEqualByComparingTo("1000.00");
    }

    @Test
    void cashInAddsAndCashOutSubtracts() {
        create(entry(CASH_IN).description("Para üstü").amount("250.50"));
        create(entry(CASH_OUT).description("Patron aldı").amount("100"));

        assertThat(balanceToday(kasa)).isEqualByComparingTo("1150.50");
    }

    @Test
    void cardAndTransferDoNotTouchCash() {
        create(entry(SALE).method(CARD).bank(bankId).amount("500"));
        create(entry(SALE).method(TRANSFER).bank(bankId).amount("70"));
        create(entry(EXPENSE).method(CARD).bank(bankId).category(categoryId).amount("5000"));
        create(entry(EXPENSE).method(TRANSFER).bank(bankId).category(categoryId).amount("30"));

        assertThat(balanceToday(kasa)).isEqualByComparingTo("1000.00");
    }

    @Test
    void transferMovesBetweenRegisters() {
        CashRegister other = register(branch("Şube"), new BigDecimal("50.00"));

        create(entry(REGISTER_TRANSFER).counter(other.getId()).amount("400"));

        assertThat(balanceToday(kasa)).isEqualByComparingTo("600.00");
        assertThat(balanceToday(other)).isEqualByComparingTo("450.00");
    }

    @Test
    void balanceIsTheEndOfTheAskedDay() {
        create(entry(SALE).method(CASH).on(day(20)).amount("500"));
        create(entry(CASH_OUT).description("Patron aldı").on(day(27)).amount("200"));

        assertThat(cashBalanceService.balance(kasa.getId(), day(19))).isEqualByComparingTo("1000");
        assertThat(cashBalanceService.balance(kasa.getId(), day(20))).isEqualByComparingTo("1500");
        assertThat(cashBalanceService.balance(kasa.getId(), day(27))).isEqualByComparingTo("1300");
    }

    /** Aktarım iki kasayı da değiştirir; tek satırdan iki kasanın payı ayrı ayrı çıkmalı. */
    @Test
    void balancesOfSeveralRegistersAreReadTogether() {
        CashRegister other = register(branch("Şube"), new BigDecimal("50.00"));
        CashRegister untouched = register(branch("Depo önü"), new BigDecimal("70.00"));
        create(entry(REGISTER_TRANSFER).counter(other.getId()).on(day(20)).amount("400"));
        create(entry(SALE).method(CASH).on(day(20)).amount("5"));
        create(entry(SALE).method(CARD).bank(bankId).on(day(20)).amount("3000"));
        create(entry(CASH_IN).description("Para üstü").on(day(21)).amount("10"));
        LedgerEntry cancelled = stored(CASH_OUT, null, day(20), "900");
        cancelled.setCancelledAt(day(20).atTime(13, 0));
        ledgerEntryRepository.saveAndFlush(cancelled);
        List<Long> all = List.of(kasa.getId(), other.getId(), untouched.getId());

        assertBalances(all, day(20), "605.00", "450.00", "70.00");
        assertBalances(all, day(21), "615.00", "450.00", "70.00");
        assertBalances(all, day(1).minusDays(1), "1000.00", "50.00", "70.00");
        assertThat(cashBalanceService.balances(List.of(), TODAY)).isEmpty();
        assertRejected(() -> cashBalanceService.balance(-1L, TODAY), RESOURCE_NOT_FOUND);
    }

    private void assertBalances(List<Long> registerIds, LocalDate date, String... expected) {
        Map<Long, BigDecimal> balances = cashBalanceService.balances(registerIds, date);
        assertThat(registerIds.stream().map(id -> balances.get(id).setScale(2).toPlainString()))
                .containsExactly(expected);
    }

    @Test
    void cancelledEntriesDoNotCount() {
        LedgerEntry cancelled = stored(CASH_OUT, null, day(20), "900");
        cancelled.setCancelledAt(day(20).atTime(13, 0));
        ledgerEntryRepository.save(cancelled);

        assertThat(balanceToday(kasa)).isEqualByComparingTo("1000");
    }

    /** Sayım farkı yalnızca gün kapanışında yazılır; yönü yine türden gelir. */
    @Test
    void countSurplusAddsAndCountShortageSubtracts() {
        stored(COUNT_SURPLUS, null, day(20), "200");
        assertThat(balanceToday(kasa)).isEqualByComparingTo("1200");

        stored(COUNT_SHORTAGE, null, day(21), "50");
        assertThat(balanceToday(kasa)).isEqualByComparingTo("1150");
    }

    /** Aynı gün içindeki sıra değil gün sonu önemlidir. */
    @Test
    void aDayIsJudgedByItsEndNotByTheOrderWithinIt() {
        stored(CASH_OUT, null, day(20), "1500");
        stored(SALE, CASH, day(20), "600");

        assertThatCode(() -> cashBalanceService.assertNeverNegative(kasa.getId(), day(1)))
                .doesNotThrowAnyException();
    }

    @Test
    void backdatedExpenseThatBreaksALaterDayIsRejected() {
        create(entry(BANK_DEPOSIT).bank(bankId).on(day(27)).amount("900").description("Cuma yatırması"));
        LedgerRequests expense = entry(EXPENSE).method(CASH).category(categoryId).on(day(20)).amount("200");

        assertThatThrownBy(() -> create(expense))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(LEDGER_CASH_NEGATIVE))
                .hasMessageContaining("27.12.2026")
                .hasMessageContaining("Cuma yatırması");
    }

    /** Açıklaması olmayan çıkış türünün Türkçe adıyla anılır; kartla gider "nakit çıkışı" değildir. */
    @Test
    void theMessageFallsBackToTheTypeNameOfTheLastCashOut() {
        create(entry(BANK_DEPOSIT).bank(bankId).amount("900"));
        create(entry(EXPENSE).method(CARD).bank(bankId).category(categoryId).description("Kartla kira"));

        assertThatThrownBy(() -> create(entry(BANK_DEPOSIT).bank(bankId).amount("200").description(" ")))
                .hasMessageContaining("28.12.2026")
                .hasMessageContaining("Kasadan bankaya")
                .hasMessageNotContaining("Kartla kira");
    }

    @Test
    void onlyOpenClosingsLockDays() {
        assertThat(cashBalanceService.lockedThrough(kasa.getId())).isEmpty();
        closing(day(10), false);
        closing(day(20), false);
        closing(day(25), true);

        assertThat(cashBalanceService.lockedThrough(kasa.getId())).contains(day(20));
        assertRejected(() -> cashBalanceService.assertUnlocked(kasa.getId(), day(20)), LEDGER_DAY_LOCKED);
        assertRejected(() -> cashBalanceService.assertUnlocked(kasa.getId(), day(5)), LEDGER_DAY_LOCKED);
        assertThatCode(() -> cashBalanceService.assertUnlocked(kasa.getId(), day(21))).doesNotThrowAnyException();
    }

    @Test
    void entryOnAClosedDayIsRejected() {
        closing(day(27), false);

        assertRejected(() -> create(entry(SALE).method(CASH).on(day(27))), LEDGER_DAY_LOCKED);
        assertThatCode(() -> create(entry(SALE).method(CASH))).doesNotThrowAnyException();
    }

    @Test
    void transferRespectsTheLockOfEitherRegister() {
        CashRegister other = register(branch("Şube"), BigDecimal.ZERO);
        closing(other, day(28), false);

        assertRejected(() -> create(entry(REGISTER_TRANSFER).counter(other.getId())), LEDGER_DAY_LOCKED);
    }

    private static LocalDate day(int dayOfDecember) {
        return LocalDate.of(2026, 12, dayOfDecember);
    }

    private LedgerRequests entry(LedgerEntryType type) {
        return LedgerRequests.of(type).register(kasa.getId());
    }

    private void create(LedgerRequests request) {
        entryService.create(request.build());
    }

    private BigDecimal balanceToday(CashRegister register) {
        return cashBalanceService.balance(register.getId(), TODAY);
    }

    private LedgerEntry stored(LedgerEntryType type, LedgerPaymentMethod method, LocalDate date, String amount) {
        LedgerEntry entry = new LedgerEntry();
        entry.setType(type);
        entry.setMethod(method);
        entry.setEntryDate(date);
        entry.setAmount(new BigDecimal(amount));
        entry.setRegister(kasa);
        entry.setCreatedBy("admin");
        entry.setCreatedAt(date.atTime(12, 0));
        return ledgerEntryRepository.save(entry);
    }

    private void closing(LocalDate date, boolean reopened) {
        closing(kasa, date, reopened);
    }

    private void closing(CashRegister register, LocalDate date, boolean reopened) {
        DayClosing closing = new DayClosing();
        closing.setRegister(register);
        closing.setClosingDate(date);
        closing.setExpected(BigDecimal.ZERO);
        closing.setCounted(BigDecimal.ZERO);
        closing.setClosedBy("admin");
        closing.setClosedAt(date.atTime(20, 0));
        if (reopened) {
            closing.setReopenedBy("admin");
            closing.setReopenedAt(date.atTime(21, 0));
        }
        dayClosingRepository.save(closing);
    }
}
