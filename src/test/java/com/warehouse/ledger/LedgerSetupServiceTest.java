package com.warehouse.ledger;

import com.warehouse.dto.ledger.BranchDto;
import com.warehouse.dto.ledger.GrantDto;
import com.warehouse.dto.ledger.GrantRequest;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.dto.ledger.LedgerMeDto;
import com.warehouse.dto.ledger.LedgerSetupDto;
import com.warehouse.dto.ledger.NamedItemDto;
import com.warehouse.dto.ledger.NamedItemRequest;
import com.warehouse.dto.ledger.RegisterDto;
import com.warehouse.dto.ledger.RegisterRequest;
import com.warehouse.entity.UserRole;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.LedgerHistoryService;
import com.warehouse.service.ledger.LedgerSetupService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.exception.ErrorCode.DUPLICATE_KEY;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.LEDGER_STALE;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tanımlar, hareketlerin dayandığı zemindir: yetkisiz biri mağaza görür ya da açar, açılış
 * nakdi kapanmış bir günün altından sessizce değişir ya da nakitli kasa kaybolursa sonraki
 * bütün rakamlar yanlış çıkar. H2'de V119'un kısıtları olmadığı için kuralları servis tutar.
 */
class LedgerSetupServiceTest extends LedgerTestBase {

    private static final BigDecimal OPENING_CASH = new BigDecimal("3500.00");

    @Autowired
    private LedgerSetupService setupService;
    @Autowired
    private LedgerHistoryService historyService;
    @Autowired
    private DayClosingRepository dayClosingRepository;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    private Branch merkez;
    private Branch sube;

    @BeforeEach
    void branches() {
        merkez = branch("Merkez");
        sube = branch("Şube");
    }

    @Test
    void setupReturnsOnlyVisibleBranches() {
        register(merkez, OPENING_CASH);
        register(sube, OPENING_CASH);
        grant("ayse", merkez, RECORD);
        login("ayse", "FINANCE");

        LedgerSetupDto setup = setupService.setup();

        assertThat(setup.branches()).extracting(BranchDto::id).containsExactly(merkez.getId());
        assertThat(setup.branches().get(0).level()).isEqualTo(RECORD);
        assertThat(setup.branches().get(0).registers()).extracting(RegisterDto::name).containsExactly("Merkez kasa");
        assertThat(setup.branches().get(0).registers().get(0).openingEditable()).isFalse();
        assertThat(setupService.me()).isEqualTo(new LedgerMeDto(false, true, Map.of(merkez.getId(), RECORD)));
    }

    @Test
    void personWithoutGrantsGetsNothingButCanAskWhoTheyAre() {
        login("yabanci", "STOCK_IN");

        assertThat(setupService.me()).isEqualTo(new LedgerMeDto(false, false, Map.of()));
        assertThat(setupService.setup()).isEqualTo(new LedgerSetupDto(List.of(), List.of(), List.of()));
    }

    @Test
    void branchManagerCanAddRegisterButNotEditIt() {
        grant("ayse", merkez, MANAGE);
        login("ayse", "FINANCE");

        RegisterDto created = setupService.createRegister(newRegister(merkez, "Ön kasa", "100.00"));

        assertThat(created.branchId()).isEqualTo(merkez.getId());
        assertRejected(() -> setupService.updateRegister(created.id(), change(created, "Arka kasa")),
                UNAUTHORIZED_ACTION);
    }

    @Test
    void registerOfAnotherBranchLooksMissing() {
        CashRegister other = register(sube, OPENING_CASH);
        grant("ayse", merkez, MANAGE);
        login("ayse", "FINANCE");

        assertRejected(() -> setupService.createRegister(newRegister(sube, "Ön kasa", "0")), RESOURCE_NOT_FOUND);
        assertRejected(() -> setupService.updateRegister(other.getId(), change(other, OPENING_CASH, true)),
                RESOURCE_NOT_FOUND);
    }

    @Test
    void missingRecordsAreNotFoundEvenForAdmin() {
        login("admin", "ADMIN");
        NamedItemRequest item = new NamedItemRequest("Yeni", true);

        assertRejected(() -> setupService.updateBranch(-1L, item), RESOURCE_NOT_FOUND);
        assertRejected(() -> setupService.updateBank(-1L, item), RESOURCE_NOT_FOUND);
        assertRejected(() -> setupService.updateCategory(-1L, item), RESOURCE_NOT_FOUND);
        assertRejected(() -> setupService.createRegister(
                new RegisterRequest(-1L, "Kasa", BigDecimal.ZERO, TODAY, null, null)), RESOURCE_NOT_FOUND);
        assertRejected(() -> setupService.saveGrant(new GrantRequest(-1L, merkez.getId(), VIEW)), RESOURCE_NOT_FOUND);
        assertRejected(() -> setupService.saveGrant(new GrantRequest(user("ayse").getId(), -1L, VIEW)),
                RESOURCE_NOT_FOUND);
    }

    @Test
    void onlyAdminCreatesBranchBankCategoryAndGrants() {
        grant("ayse", merkez, MANAGE);
        Long userId = user("mehmet").getId();
        login("ayse", "FINANCE");
        NamedItemRequest item = new NamedItemRequest("Yeni", true);

        assertRejected(() -> setupService.createBranch(item), UNAUTHORIZED_ACTION);
        assertRejected(() -> setupService.createBank(item), UNAUTHORIZED_ACTION);
        assertRejected(() -> setupService.createCategory(item), UNAUTHORIZED_ACTION);
        assertRejected(() -> setupService.saveGrant(new GrantRequest(userId, merkez.getId(), VIEW)),
                UNAUTHORIZED_ACTION);
        assertRejected(() -> setupService.grants(), UNAUTHORIZED_ACTION);
    }

    @Test
    void adminDefinesAndDeactivatesNamedItems() {
        login("admin", "ADMIN");

        BranchDto depo = setupService.createBranch(new NamedItemRequest("  Çarşı ", null));
        NamedItemDto bank = setupService.createBank(new NamedItemRequest("Deneme Bankası", null));
        NamedItemDto category = setupService.createCategory(new NamedItemRequest("Temizlik", null));
        setupService.updateBranch(depo.id(), new NamedItemRequest("Çarşı", false));
        setupService.updateBank(bank.id(), new NamedItemRequest("Deneme Bankası", false));
        setupService.updateCategory(category.id(), new NamedItemRequest("Temizlik", false));

        assertThat(depo.name()).isEqualTo("Çarşı");
        assertThat(depo.active()).isTrue();
        LedgerSetupDto setup = setupService.setup();
        assertThat(setup.branches()).filteredOn(b -> b.id().equals(depo.id()))
                .extracting(BranchDto::active).containsExactly(false);
        assertThat(setup.banks()).contains(new NamedItemDto(bank.id(), "Deneme Bankası", false));
        assertThat(setup.categories()).contains(new NamedItemDto(category.id(), "Temizlik", false));
    }

    @Test
    void duplicateBranchNameIsRejected() {
        login("admin", "ADMIN");

        assertRejected(() -> setupService.createBranch(new NamedItemRequest("Merkez", true)), DUPLICATE_KEY);
        assertRejected(() -> setupService.createBranch(new NamedItemRequest("  MERKEZ ", true)), DUPLICATE_KEY);
        assertRejected(() -> setupService.updateBranch(sube.getId(), new NamedItemRequest("merkez", true)),
                DUPLICATE_KEY);
    }

    @Test
    void namesAreComparedWithTurkishCaseRules() {
        login("admin", "ADMIN");
        setupService.createBank(new NamedItemRequest("IŞIK", true));
        setupService.createCategory(new NamedItemRequest("İkram", true));

        assertRejected(() -> setupService.createBank(new NamedItemRequest("ışık", true)), DUPLICATE_KEY);
        assertRejected(() -> setupService.createCategory(new NamedItemRequest("ikram", true)), DUPLICATE_KEY);
    }

    @Test
    void registerNameIsUniqueWithinItsBranchOnly() {
        register(merkez, OPENING_CASH);
        login("admin", "ADMIN");

        assertRejected(() -> setupService.createRegister(newRegister(merkez, " merkez KASA ", "0")), DUPLICATE_KEY);
        assertThat(setupService.createRegister(newRegister(sube, "Merkez kasa", "0")).id()).isNotNull();
    }

    @Test
    void blankOrTooLongNameIsRejected() {
        login("admin", "ADMIN");

        assertRejected(() -> setupService.createBank(new NamedItemRequest("   ", true)),
                ErrorCode.REQUIRED_FIELD_MISSING);
        assertRejected(() -> setupService.createBank(new NamedItemRequest("a".repeat(101), true)), INVALID_VALUE);
    }

    @Test
    void openingCashAndDateAreValidated() {
        login("admin", "ADMIN");

        assertRejected(() -> setupService.createRegister(newRegister(merkez, "Kasa", "-1")), INVALID_VALUE);
        assertRejected(() -> setupService.createRegister(newRegister(merkez, "Kasa", "10.005")), INVALID_VALUE);
        assertRejected(() -> setupService.createRegister(newRegister(merkez, "Kasa", "1000000000000")),
                INVALID_VALUE);
        assertRejected(() -> setupService.createRegister(new RegisterRequest(
                merkez.getId(), "Kasa", BigDecimal.ZERO, TODAY.plusDays(1), null, null)), INVALID_VALUE);
    }

    @Test
    void openingCashEditIsRecorded() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        login("admin", "ADMIN");

        RegisterDto updated = setupService.updateRegister(kasa.getId(), change(kasa, new BigDecimal("4000"), true));

        assertThat(updated.openingCash()).isEqualByComparingTo("4000");
        assertThat(updated.version()).isEqualTo(1L);
        List<LedgerHistoryDto> history = historyService.list(LedgerHistoryService.REGISTER, kasa.getId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).changedBy()).isEqualTo("admin");
        assertThat(history.get(0).changedAt()).isEqualTo(TODAY.atTime(12, 0));
        assertThat(history.get(0).before().get("openingCash").asText()).isEqualTo("3500.00");
        assertThat(history.get(0).after().get("openingCash").asText()).isEqualTo("4000.00");
    }

    @Test
    void staleRegisterVersionIsRejected() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        login("admin", "ADMIN");
        RegisterRequest stale = new RegisterRequest(
                null, "Ana kasa", OPENING_CASH, kasa.getOpeningDate(), true, kasa.getVersion() + 1);

        assertRejected(() -> setupService.updateRegister(kasa.getId(), stale), LEDGER_STALE);
    }

    @Test
    void openingCashIsFixedAfterFirstClosing() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        reopenedClosing(kasa);
        login("admin", "ADMIN");

        assertRejected(() -> setupService.updateRegister(kasa.getId(), change(kasa, new BigDecimal("4000"), true)),
                INVALID_VALUE);
        RegisterDto renamed = setupService.updateRegister(kasa.getId(), new RegisterRequest(
                null, "Ana kasa", new BigDecimal("3500"), kasa.getOpeningDate(), true, kasa.getVersion()));

        assertThat(renamed.name()).isEqualTo("Ana kasa");
        assertThat(renamed.openingEditable()).isFalse();
    }

    @Test
    void openingDateCannotMoveAfterFirstEntry() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        cashSale(kasa, LocalDate.of(2026, 12, 20));
        login("admin", "ADMIN");

        assertRejected(() -> setupService.updateRegister(kasa.getId(), openedOn(kasa, LocalDate.of(2026, 12, 22))),
                INVALID_VALUE);

        RegisterDto moved = setupService.updateRegister(kasa.getId(), openedOn(kasa, LocalDate.of(2026, 12, 20)));
        assertThat(moved.openingDate()).isEqualTo(LocalDate.of(2026, 12, 20));
    }

    @Test
    void registerWithCashCannotBeDeactivated() {
        CashRegister full = register(merkez, OPENING_CASH);
        CashRegister empty = register(sube, BigDecimal.ZERO);
        login("admin", "ADMIN");

        assertRejected(() -> setupService.updateRegister(full.getId(), change(full, OPENING_CASH, false)),
                INVALID_VALUE);
        assertThat(setupService.updateRegister(empty.getId(), change(empty, BigDecimal.ZERO, false)).active())
                .isFalse();
    }

    @Test
    void deactivationLooksAtTodaysCashNotAtOpeningCash() {
        CashRegister emptied = register(merkez, OPENING_CASH);
        cashEntry(emptied, LedgerEntryType.CASH_OUT, null, OPENING_CASH);
        CashRegister filled = register(sube, BigDecimal.ZERO);
        cashEntry(filled, LedgerEntryType.SALE, LedgerPaymentMethod.CASH, BigDecimal.TEN);
        login("admin", "ADMIN");

        assertThat(setupService.updateRegister(emptied.getId(), change(emptied, OPENING_CASH, false)).active())
                .isFalse();
        assertRejected(() -> setupService.updateRegister(filled.getId(), change(filled, BigDecimal.ZERO, false)),
                INVALID_VALUE);
    }

    /** Pasif kasa sonradan para tutsa da adı düzeltilebilmeli; kontrol yalnızca pasife alırken. */
    @Test
    void inactiveRegisterCanStillBeRenamed() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        kasa.setActive(false);
        cashRegisterRepository.saveAndFlush(kasa);
        login("admin", "ADMIN");

        RegisterDto renamed = setupService.updateRegister(kasa.getId(), new RegisterRequest(
                null, "Eski kasa", OPENING_CASH, kasa.getOpeningDate(), false, kasa.getVersion()));

        assertThat(renamed.name()).isEqualTo("Eski kasa");
    }

    @Test
    void openingCashCannotBeLoweredBelowWhatALaterDaySpent() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        cashEntry(kasa, LedgerEntryType.CASH_OUT, null, new BigDecimal("3000"));
        login("admin", "ADMIN");

        assertRejected(() -> setupService.updateRegister(kasa.getId(), change(kasa, new BigDecimal("2999"), true)),
                ErrorCode.LEDGER_CASH_NEGATIVE);
    }

    @Test
    void openingDateIsFixedAfterFirstClosing() {
        CashRegister kasa = register(merkez, OPENING_CASH);
        reopenedClosing(kasa);
        login("admin", "ADMIN");

        assertRejected(() -> setupService.updateRegister(kasa.getId(), openedOn(kasa, LocalDate.of(2026, 12, 2))),
                INVALID_VALUE);
    }

    @Test
    void registerCannotBeAddedToAnInactiveBranch() {
        merkez.setActive(false);
        branchRepository.saveAndFlush(merkez);
        login("admin", "ADMIN");

        assertRejected(() -> setupService.createRegister(newRegister(merkez, "Kasa", "0")), INVALID_VALUE);
    }

    @Test
    void branchManagerCannotEditBranchBankOrCategory() {
        login("admin", "ADMIN");
        Long bankId = setupService.createBank(new NamedItemRequest("Deneme Bankası", true)).id();
        Long categoryId = setupService.createCategory(new NamedItemRequest("Temizlik", true)).id();
        grant("ayse", merkez, MANAGE);
        login("ayse", "FINANCE");
        NamedItemRequest item = new NamedItemRequest("Yeni", false);

        assertRejected(() -> setupService.updateBranch(merkez.getId(), item), UNAUTHORIZED_ACTION);
        assertRejected(() -> setupService.updateBank(bankId, item), UNAUTHORIZED_ACTION);
        assertRejected(() -> setupService.updateCategory(categoryId, item), UNAUTHORIZED_ACTION);
    }

    @Test
    void grantsListExcludesAdmins() {
        grant("ayse", merkez, VIEW);
        user("mehmet");
        login("admin", "ADMIN");

        List<GrantDto> grants = setupService.grants();

        assertThat(grants).extracting(GrantDto::username).contains("ayse", "mehmet").doesNotContain("admin");
        assertThat(grants).filteredOn(g -> g.username().equals("ayse"))
                .extracting(GrantDto::levels).containsExactly(Map.of(merkez.getId(), VIEW));
    }

    @Test
    void grantIsSetChangedRemovedAndRecorded() {
        Long userId = user("ayse").getId();
        login("admin", "ADMIN");

        setupService.saveGrant(new GrantRequest(userId, merkez.getId(), VIEW));
        GrantDto raised = setupService.saveGrant(new GrantRequest(userId, merkez.getId(), MANAGE));
        GrantDto removed = setupService.saveGrant(new GrantRequest(userId, merkez.getId(), null));
        setupService.saveGrant(new GrantRequest(userId, merkez.getId(), null));

        assertThat(raised.levels()).isEqualTo(Map.of(merkez.getId(), MANAGE));
        assertThat(removed.levels()).isEmpty();
        assertThat(branchGrantRepository.findByUserId(userId)).isEmpty();
        List<LedgerHistoryDto> history = historyService.list(LedgerHistoryService.GRANT, userId);
        assertThat(history).extracting(LedgerHistoryDto::action).containsExactly("CREATE", "UPDATE", "REMOVE");
        assertThat(history.get(1).before().get("level").asText()).isEqualTo("VIEW");
        assertThat(history.get(1).after().get("level").asText()).isEqualTo("MANAGE");
        assertThat(history.get(2).after()).isNull();
    }

    @Test
    void adminCannotBeGivenAGrant() {
        Long adminId = userRepository.findByUsername("admin").orElseThrow().getId();
        assertThat(userRepository.findById(adminId).orElseThrow().getRole()).isEqualTo(UserRole.ADMIN);
        login("admin", "ADMIN");

        assertRejected(() -> setupService.saveGrant(new GrantRequest(adminId, merkez.getId(), VIEW)), INVALID_VALUE);
    }

    private static void assertRejected(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private RegisterRequest newRegister(Branch branch, String name, String openingCash) {
        return new RegisterRequest(branch.getId(), name, new BigDecimal(openingCash), TODAY, null, null);
    }

    private static RegisterRequest change(RegisterDto register, String name) {
        return new RegisterRequest(null, name, register.openingCash(), register.openingDate(), true,
                register.version());
    }

    private static RegisterRequest change(CashRegister register, BigDecimal openingCash, boolean active) {
        return new RegisterRequest(null, register.getName(), openingCash, register.getOpeningDate(), active,
                register.getVersion());
    }

    private static RegisterRequest openedOn(CashRegister register, LocalDate openingDate) {
        return new RegisterRequest(null, register.getName(), register.getOpeningCash(), openingDate, true,
                register.getVersion());
    }

    /** Geri açılmış olan da "ilk kapanış" sayılır. */
    private void reopenedClosing(CashRegister register) {
        DayClosing closing = new DayClosing();
        closing.setRegister(register);
        closing.setClosingDate(TODAY.minusDays(1));
        closing.setExpected(OPENING_CASH);
        closing.setCounted(OPENING_CASH);
        closing.setClosedBy("admin");
        closing.setClosedAt(TODAY.atStartOfDay());
        closing.setReopenedBy("admin");
        closing.setReopenedAt(TODAY.atStartOfDay());
        dayClosingRepository.save(closing);
    }

    private void cashSale(CashRegister register, LocalDate date) {
        entry(register, LedgerEntryType.SALE, LedgerPaymentMethod.CASH, date, BigDecimal.TEN);
    }

    private void cashEntry(CashRegister register, LedgerEntryType type, LedgerPaymentMethod method,
                           BigDecimal amount) {
        entry(register, type, method, LocalDate.of(2026, 12, 10), amount);
    }

    private void entry(CashRegister register, LedgerEntryType type, LedgerPaymentMethod method,
                       LocalDate date, BigDecimal amount) {
        LedgerEntry entry = new LedgerEntry();
        entry.setType(type);
        entry.setMethod(method);
        entry.setEntryDate(date);
        entry.setAmount(amount);
        entry.setRegister(register);
        entry.setCreatedBy("ayse");
        entry.setCreatedAt(date.atStartOfDay());
        ledgerEntryRepository.save(entry);
    }
}
