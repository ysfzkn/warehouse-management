package com.warehouse.ledger;

import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.LedgerEntryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_DEPOSIT;
import static com.warehouse.enums.ledger.LedgerEntryType.BANK_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.CASH_IN;
import static com.warehouse.enums.ledger.LedgerEntryType.EXPENSE;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_INSTALMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_RECEIVABLE;
import static com.warehouse.enums.ledger.LedgerEntryType.REGISTER_TRANSFER;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Deftere yanlış bir satır girerse rakamlar sessizce bozulur: eksik bankalı kart satışı
 * beklemede görünmez, kayıtçı düne yazar, başka mağazanın kasasına para işlenir. H2'de
 * V119'un kısıtları olmadığı için hepsini servis tutar.
 */
class LedgerEntryCreateTest extends LedgerTestBase {

    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private BankRepository bankRepository;
    @Autowired
    private ExpenseCategoryRepository categoryRepository;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private CashRegister subeKasa;
    private Bank bank;
    private Bank secondBank;
    private ExpenseCategory category;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, new BigDecimal("1000.00"));
        subeKasa = register(sube, new BigDecimal("1000.00"));
        bank = new Bank();
        bank.setName("Deneme Bankası");
        bankRepository.save(bank);
        secondBank = new Bank();
        secondBank.setName("Öteki Banka");
        bankRepository.save(secondBank);
        category = new ExpenseCategory();
        category.setName("Deneme gideri");
        categoryRepository.save(category);
        login("admin", "ADMIN");
    }

    /** Geçerli istek her tür için kaydedilir; aşağıdaki eksik ve fazla alan testleri bunlardan türer. */
    @ParameterizedTest
    @EnumSource(value = LedgerEntryType.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"BANK_SETTLEMENT", "COUNT_SURPLUS", "COUNT_SHORTAGE"})
    void completeRequestIsSaved(LedgerEntryType type) {
        LedgerEntryDto created = entryService.create(valid(type).build());

        assertThat(created.id()).isNotNull();
        assertThat(created.type()).isEqualTo(type);
        assertThat(created.amount()).isEqualTo(new BigDecimal("100.00"));
        assertThat(created.settled()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "SALE, register", "SALE, method", "SALE, bank",
            "EXPENSE, register", "EXPENSE, method", "EXPENSE, category", "EXPENSE, bank",
            "BANK_DEPOSIT, register", "BANK_DEPOSIT, bank",
            "CASH_IN, register", "CASH_IN, description",
            "CASH_OUT, register", "CASH_OUT, description",
            "REGISTER_TRANSFER, register", "REGISTER_TRANSFER, counter",
            "OPENING_RECEIVABLE, bank",
            "INSTALMENT_COLLECTION, register", "INSTALMENT_COLLECTION, method", "INSTALMENT_COLLECTION, plan",
            "OPENING_INSTALMENT, register", "OPENING_INSTALMENT, customer",
            "BANK_TRANSFER, bank", "BANK_TRANSFER, counterBank",
            "BANK_IN, bank", "BANK_IN, register", "BANK_IN, description",
            "BANK_OUT, bank", "BANK_OUT, register", "BANK_OUT, description"
    })
    void missingFieldsAreRejected(LedgerEntryType type, String field) {
        LedgerRequests request = valid(type);
        if (field.equals("bank") && (type == SALE || type == EXPENSE)) {
            request.method(CARD);
        }
        clear(request, field);

        assertRejected(() -> entryService.create(request.build()), REQUIRED_FIELD_MISSING);
    }

    @ParameterizedTest
    @CsvSource({
            "SALE, bank", "SALE, category", "SALE, counter",
            "EXPENSE, bank", "EXPENSE, counter",
            "BANK_DEPOSIT, method", "BANK_DEPOSIT, category", "BANK_DEPOSIT, counter",
            "CASH_IN, method", "CASH_IN, bank", "CASH_IN, category",
            "CASH_OUT, bank", "CASH_OUT, counter",
            "REGISTER_TRANSFER, bank", "REGISTER_TRANSFER, method",
            "OPENING_RECEIVABLE, register", "OPENING_RECEIVABLE, method", "OPENING_RECEIVABLE, category",
            "OPENING_INSTALMENT, bank", "OPENING_INSTALMENT, method", "BANK_TRANSFER, register",
            "BANK_TRANSFER, method", "BANK_IN, method", "BANK_OUT, category", "BANK_IN, customer",
            "SALE, counterBank", "SALE, plan"
    })
    void extraFieldsAreRejected(LedgerEntryType type, String field) {
        LedgerRequests request = valid(type);
        switch (field) {
            case "bank" -> request.bank(bank.getId());
            case "category" -> request.category(category.getId());
            case "counter" -> request.counter(subeKasa.getId());
            case "method" -> request.method(CASH);
            case "register" -> request.register(kasa.getId());
            case "customer" -> request.customer("Ayşe", null);
            case "counterBank" -> request.counterBank(secondBank.getId());
            case "plan" -> request.plan(1L);
            default -> throw new IllegalArgumentException(field);
        }

        assertRejected(() -> entryService.create(request.build()), INVALID_VALUE);
    }

    @ParameterizedTest
    @EnumSource(value = LedgerEntryType.class, names = {"BANK_SETTLEMENT", "COUNT_SURPLUS", "COUNT_SHORTAGE"})
    void systemTypesCannotBeEntered(LedgerEntryType type) {
        assertRejected(() -> entryService.create(LedgerRequests.of(type).register(kasa.getId()).build()),
                INVALID_VALUE);
    }

    @Test
    void typeDateAmountAndRequestIdAreRequired() {
        assertRejected(() -> entryService.create(LedgerRequests.of(null).build()), REQUIRED_FIELD_MISSING);
        assertRejected(() -> entryService.create(valid(SALE).on(null).build()), REQUIRED_FIELD_MISSING);
        assertRejected(() -> entryService.create(valid(SALE).amount(null).build()), REQUIRED_FIELD_MISSING);
        assertRejected(() -> entryService.create(valid(SALE).requestId(null).build()), REQUIRED_FIELD_MISSING);
    }

    @Test
    void amountMustBePositiveWithTwoDecimals() {
        for (String amount : new String[] {"0", "-5", "1.005", "1000000000000"}) {
            assertRejected(() -> entryService.create(valid(SALE).amount(amount).build()), INVALID_VALUE);
        }
        assertThat(entryService.create(valid(SALE).amount("1250.50").build()).amount())
                .isEqualTo(new BigDecimal("1250.50"));
    }

    @Test
    void descriptionIsTrimmedAndLimited() {
        assertThat(entryService.create(valid(SALE).description("  kapora ").build()).description())
                .isEqualTo("kapora");
        assertThat(entryService.create(valid(SALE).description("   ").build()).description()).isNull();
        assertRejected(() -> entryService.create(valid(SALE).description("a".repeat(301)).build()), INVALID_VALUE);
    }

    @Test
    void transferNeedsTwoDifferentRegisters() {
        assertRejected(() -> entryService.create(valid(REGISTER_TRANSFER).counter(kasa.getId()).build()),
                INVALID_VALUE);
    }

    @Test
    void futureDateAndDateBeforeOpeningAreRejected() {
        assertRejected(() -> entryService.create(valid(SALE).on(LocalDate.of(2026, 12, 29)).build()), INVALID_VALUE);
        assertRejected(() -> entryService.create(valid(SALE).on(LocalDate.of(2026, 11, 30)).build()), INVALID_VALUE);
    }

    @Test
    void transferCannotPredateTheReceivingRegister() {
        subeKasa.setOpeningDate(LocalDate.of(2026, 12, 20));
        cashRegisterRepository.saveAndFlush(subeKasa);

        assertRejected(() -> entryService.create(
                valid(REGISTER_TRANSFER).on(LocalDate.of(2026, 12, 19)).build()), INVALID_VALUE);
    }

    /** Ekran gece yarısından sonra açık kaldıysa kayıtçı sebebi görmelidir. */
    @Test
    void recorderCannotWriteToYesterday() {
        grant("ayse", merkez, RECORD);
        grant("mehmet", merkez, MANAGE);
        LocalDate yesterday = TODAY.minusDays(1);
        login("ayse", "FINANCE");

        assertThatThrownBy(() -> entryService.create(valid(SALE).on(yesterday).build()))
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(UNAUTHORIZED_ACTION))
                .hasMessage("Geçmiş güne yalnızca yönetme yetkisi olan kişi kayıt girebilir.");

        login("mehmet", "FINANCE");
        assertThat(entryService.create(valid(SALE).on(yesterday).build()).date()).isEqualTo(yesterday);
    }

    @Test
    void viewerCannotWriteAndOpeningReceivableIsAdminOnly() {
        grant("ayse", merkez, VIEW);
        grant("mehmet", merkez, MANAGE);

        login("ayse", "FINANCE");
        assertRejected(() -> entryService.create(valid(SALE).build()), UNAUTHORIZED_ACTION);
        login("mehmet", "FINANCE");
        assertRejected(() -> entryService.create(valid(OPENING_RECEIVABLE).build()), UNAUTHORIZED_ACTION);
    }

    @Test
    void transferNeedsRecordOnBothBranches() {
        grant("ayse", merkez, RECORD);
        grant("mehmet", merkez, RECORD);
        grant("mehmet", sube, VIEW);

        login("ayse", "FINANCE");
        assertRejected(() -> entryService.create(valid(REGISTER_TRANSFER).build()), RESOURCE_NOT_FOUND);
        login("mehmet", "FINANCE");
        assertRejected(() -> entryService.create(valid(REGISTER_TRANSFER).build()), UNAUTHORIZED_ACTION);
    }

    @Test
    void otherBranchRegisterLooksMissing() {
        grant("ayse", merkez, RECORD);
        login("ayse", "FINANCE");

        assertRejected(() -> entryService.create(valid(SALE).register(subeKasa.getId()).build()), RESOURCE_NOT_FOUND);
    }

    @Test
    void missingRecordsAreNotFoundEvenForAdmin() {
        assertRejected(() -> entryService.create(valid(SALE).register(-1L).build()), RESOURCE_NOT_FOUND);
        assertRejected(() -> entryService.create(valid(REGISTER_TRANSFER).counter(-1L).build()), RESOURCE_NOT_FOUND);
        assertRejected(() -> entryService.create(valid(BANK_DEPOSIT).bank(-1L).build()), RESOURCE_NOT_FOUND);
        assertRejected(() -> entryService.create(valid(EXPENSE).category(-1L).build()), RESOURCE_NOT_FOUND);
    }

    @Test
    void inactiveBankCategoryRegisterOrBranchCannotBeUsed() {
        bank.setActive(false);
        bankRepository.saveAndFlush(bank);
        category.setActive(false);
        categoryRepository.saveAndFlush(category);

        assertInactive(valid(BANK_DEPOSIT));
        assertInactive(valid(EXPENSE));

        subeKasa.setActive(false);
        cashRegisterRepository.saveAndFlush(subeKasa);
        assertInactive(valid(SALE).register(subeKasa.getId()));
        assertInactive(valid(REGISTER_TRANSFER));

        merkez.setActive(false);
        branchRepository.saveAndFlush(merkez);
        assertInactive(valid(CASH_IN));
    }

    @Test
    void createdByIsCopiedAsText() {
        grant("ayse", merkez, RECORD);
        login("ayse", "FINANCE");

        LedgerEntryDto created = entryService.create(
                valid(EXPENSE).description("IŞIK faturası").build());

        LedgerEntry stored = ledgerEntryRepository.findById(created.id()).orElseThrow();
        assertThat(stored.getCreatedBy()).isEqualTo("ayse");
        assertThat(stored.getCreatedAt()).isEqualTo(TODAY.atTime(12, 0));
        assertThat(stored.getSearchText()).isEqualTo("isik faturasi deneme gideri ayse");
    }

    @Test
    void dtoCarriesTheNamesTheScreenShows() {
        LedgerEntryDto transfer = entryService.create(valid(REGISTER_TRANSFER).build());
        LedgerEntryDto expense = entryService.create(valid(EXPENSE).method(CARD).bank(bank.getId()).build());

        assertThat(transfer).extracting(LedgerEntryDto::branchId, LedgerEntryDto::branchName,
                        LedgerEntryDto::registerName, LedgerEntryDto::counterRegisterName,
                        LedgerEntryDto::createdBy, LedgerEntryDto::version)
                .containsExactly(merkez.getId(), "Merkez", "Merkez kasa", "Şube kasa", "admin", 0L);
        assertThat(expense).extracting(LedgerEntryDto::bankName, LedgerEntryDto::categoryName)
                .containsExactly("Deneme Bankası", "Deneme gideri");
    }

    /** Aynı requestId farklı içerikle gelse de ilk kayıt döner; ikinci satır açılmaz. */
    @Test
    void repeatedRequestReturnsTheFirstEntry() {
        UUID requestId = UUID.randomUUID();
        LedgerEntryDto first = entryService.create(valid(SALE).requestId(requestId).build());

        LedgerEntryDto repeated = entryService.create(
                valid(CASH_IN).requestId(requestId).amount("999").build());

        assertThat(repeated).isEqualTo(first);
        assertThat(ledgerEntryRepository.findAll()).extracting(LedgerEntry::getId).containsExactly(first.id());
    }

    /** Gece yarısından hemen önce kaydedilip yeniden gönderilen istek "geçmiş gün" diye reddedilmez. */
    @Test
    void repeatAfterMidnightStillReturnsTheEntry() {
        grant("ayse", merkez, RECORD);
        login("ayse", "FINANCE");
        LedgerRequests request = valid(SALE);
        LedgerEntryDto first = entryService.create(request.build());

        when(clock.today()).thenReturn(TODAY.plusDays(1));

        assertThat(entryService.create(request.build()).id()).isEqualTo(first.id());
    }

    @Test
    void repeatDoesNotLeakAnEntryAfterTheGrantIsRemoved() {
        var grant = grant("ayse", merkez, RECORD);
        login("ayse", "FINANCE");
        LedgerRequests request = valid(SALE);
        entryService.create(request.build());

        branchGrantRepository.delete(grant);

        assertRejected(() -> entryService.create(request.build()), RESOURCE_NOT_FOUND);
    }

    @Test
    void anotherPersonsRequestIdCreatesTheirOwnEntry() {
        grant("ayse", merkez, RECORD);
        grant("mehmet", merkez, RECORD);
        UUID requestId = UUID.randomUUID();
        login("ayse", "FINANCE");
        Long first = entryService.create(valid(SALE).requestId(requestId).build()).id();

        login("mehmet", "FINANCE");

        assertThat(entryService.create(valid(SALE).requestId(requestId).build()).id()).isNotEqualTo(first);
    }

    private void assertInactive(LedgerRequests request) {
        assertRejected(() -> entryService.create(request.build()), ErrorCode.INVALID_VALUE);
    }

    private LedgerRequests valid(LedgerEntryType type) {
        LedgerRequests request = LedgerRequests.of(type);
        if (type != OPENING_RECEIVABLE && type != BANK_TRANSFER) {
            request.register(kasa.getId());
        }
        return switch (type) {
            case SALE -> request.method(CASH);
            case EXPENSE -> request.method(CASH).category(category.getId());
            case BANK_DEPOSIT, OPENING_RECEIVABLE -> request.bank(bank.getId());
            case CASH_IN, CASH_OUT -> request.description("Para üstü");
            case REGISTER_TRANSFER -> request.counter(subeKasa.getId());
            case INSTALMENT_COLLECTION -> request.method(CASH).plan(entryService.create(
                    valid(OPENING_INSTALMENT).build()).id());
            case OPENING_INSTALMENT -> request.customer("Eski Müşteri", null).due(LedgerTestBase.TODAY, "100");
            case BANK_TRANSFER -> request.bank(bank.getId()).counterBank(secondBank.getId());
            case BANK_IN, BANK_OUT -> request.bank(bank.getId()).description("Kart borcu");
            default -> request;
        };
    }

    private static void clear(LedgerRequests request, String field) {
        switch (field) {
            case "register" -> request.register(null);
            case "method" -> request.method(null);
            case "bank" -> request.bank(null);
            case "category" -> request.category(null);
            case "counter" -> request.counter(null);
            case "description" -> request.description("  ");
            case "customer" -> request.customer(" ", null);
            case "counterBank" -> request.counterBank(null);
            case "plan" -> request.plan(null);
            default -> throw new IllegalArgumentException(field);
        }
    }
}
