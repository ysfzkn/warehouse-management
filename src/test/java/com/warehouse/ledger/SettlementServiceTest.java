package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.PendingBankDto;
import com.warehouse.dto.ledger.SettlementDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerEntryMapper;
import com.warehouse.service.ledger.LedgerEntryService;
import com.warehouse.service.ledger.SettlementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static com.warehouse.enums.ledger.LedgerEntryType.BANK_SETTLEMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_RECEIVABLE;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CARD;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.TRANSFER;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.LEDGER_ALREADY_SETTLED;
import static com.warehouse.exception.ErrorCode.LEDGER_STALE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Banka ödemesi satış toplamına ikinci kez para eklememeli, kesinti yanlış hesaplanmamalı ve
 * yetkisi olmayan mağazanın rakamı ödemenin üzerinden bile görünmemeli.
 */
class SettlementServiceTest extends LedgerTestBase {

    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    @Autowired
    private SettlementService settlementService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private DayClosingService closingService;
    @Autowired
    private LedgerEntryMapper entryMapper;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private BankRepository bankRepository;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private CashRegister subeKasa;
    private Bank bank;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, BigDecimal.ZERO);
        subeKasa = register(sube, BigDecimal.ZERO);
        bank = bank("Deneme Bankası");
        login("admin", "ADMIN");
    }

    @Test
    void settlementExampleFromSpec() {
        LedgerEntryDto sale = cardSale(kasa, "10000");

        SettlementDto settled = settle(SettlementRequests.of(sale).net("9800"));

        assertThat(settled.gross().toPlainString()).isEqualTo("10000.00");
        assertThat(settled.entry().amount()).isEqualByComparingTo("9800");
        assertThat(settled.entry().commission().toPlainString()).isEqualTo("200.00");
        assertThat(settled.cancellable()).isTrue();
        assertThat(settled.sales()).singleElement().satisfies(linked -> {
            assertThat(linked.id()).isEqualTo(sale.id());
            assertThat(linked.settled()).isTrue();
            assertThat(linked.settlementId()).isEqualTo(settled.entry().id());
        });
        assertThat(settlementService.pending()).isEmpty();
        assertThat(settlementService.detail(settled.entry().id())).isEqualTo(settled);

        SettlementDto undone = undo(settled);

        assertThat(undone.gross()).isEqualByComparingTo("10000");
        assertThat(undone.cancellable()).isFalse();
        assertThat(undone.entry().cancelledBy()).isEqualTo("admin");
        assertThat(undone.entry().cancelledAt()).isEqualTo(TODAY.atTime(12, 0));
        assertThat(undone.entry().cancelReason()).isEqualTo("Yanlış tutar");
        assertThat(undone.sales()).singleElement().satisfies(linked -> {
            assertThat(linked.id()).isEqualTo(sale.id());
            assertThat(linked.settled()).isFalse();
            assertThat(linked.editable()).isTrue();
        });
        assertThat(settlementService.pending()).singleElement()
                .satisfies(waiting -> assertThat(waiting.total()).isEqualByComparingTo("10000"));
    }

    @Test
    void theSettlementRowDescribesItself() {
        LedgerEntryDto first = cardSale(kasa, "100");
        LedgerEntryDto second = cardSale(kasa, "50");

        SettlementDto settled = settle(SettlementRequests.of(first, second).net("140").on(TODAY));

        assertThat(stored(settled)).satisfies(row -> {
            assertThat(row.getType()).isEqualTo(BANK_SETTLEMENT);
            assertThat(row.getEntryDate()).isEqualTo(TODAY);
            assertThat(row.getBank().getId()).isEqualTo(bank.getId());
            assertThat(row.getRegister()).isNull();
            assertThat(row.getMethod()).isNull();
            assertThat(row.getCreatedBy()).isEqualTo("admin");
            assertThat(row.getCreatedAt()).isEqualTo(TODAY.atTime(12, 0));
            assertThat(row.getDescription()).isEqualTo("Deneme Bankası ödemesi, 2 kayıt");
            assertThat(row.getSearchText()).contains("deneme bankasi", "admin");
        });
    }

    @Test
    void refundIsNotCommission() {
        SettlementDto settled = settle(SettlementRequests.of(cardSale(kasa, "10000")).net("7850").refund("2000"));

        assertThat(settled.entry().commission()).isEqualByComparingTo("150");
        assertThat(settled.entry().refundDeducted()).isEqualByComparingTo("2000");
        assertThat(settled.gross()).isEqualByComparingTo("10000");
    }

    @Test
    void netMayBeZeroButCommissionNotNegative() {
        LedgerEntryDto sale = cardSale(kasa, "10000");

        assertRejected(() -> settle(SettlementRequests.of(sale).net("10001")), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).net("0").refund("10000.01")), INVALID_VALUE);
        SettlementDto settled = settle(SettlementRequests.of(sale).net("0").refund("10000"));

        assertThat(settled.entry().amount()).isEqualByComparingTo("0");
        assertThat(settled.entry().commission()).isEqualByComparingTo("0");
    }

    @Test
    void amountsMustBeStorableAndNotNegative() {
        LedgerEntryDto sale = cardSale(kasa, "100");

        assertRejected(() -> settle(SettlementRequests.of(sale).net("-1")), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).net("99.005")), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).refund("-1")), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).net("90").refund("1.005")), INVALID_VALUE);
    }

    @Test
    void everyFieldIsRequired() {
        LedgerEntryDto sale = cardSale(kasa, "100");

        assertRejected(() -> settle(SettlementRequests.of(sale).requestId(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).bank(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).on(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).net(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).refund(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).gross(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).entries(null)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settle(SettlementRequests.of(sale).entries(Arrays.asList(sale.id(), null))),
                REQUIRED_FIELD_MISSING);
    }

    @Test
    void dateRules() {
        LedgerEntryDto older = cardSale(kasa, "100", YESTERDAY.minusDays(1));
        LedgerEntryDto newest = cardSale(kasa, "100", YESTERDAY);

        assertRejected(() -> settle(SettlementRequests.of(older, newest).on(YESTERDAY.minusDays(1))), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(older, newest).on(TODAY.plusDays(1))), INVALID_VALUE);
        assertThat(settle(SettlementRequests.of(older, newest).on(YESTERDAY)).entry().date()).isEqualTo(YESTERDAY);
    }

    @Test
    void rejectsMixedBanksCashSalesCancelledAndDuplicates() {
        LedgerEntryDto sale = cardSale(kasa, "100");
        Bank otherBank = bank("Başka Banka");
        LedgerEntryDto otherBankSale = create(sale(kasa, CARD).bank(otherBank.getId()));
        LedgerEntryDto cash = create(sale(kasa, CASH));
        LedgerEntryDto transfer = create(sale(kasa, TRANSFER).bank(bank.getId()));
        LedgerEntryDto cancelled = cardSale(kasa, "100");
        entryService.cancel(cancelled.id(), new CancelRequest("Yanlış", cancelled.version()));

        assertRejected(() -> settle(SettlementRequests.of(sale, otherBankSale)), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).bank(otherBank.getId())), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale, cash)), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale, transfer)), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale, cancelled)), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).entries(List.of())), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale, sale)), INVALID_VALUE);
        assertRejected(() -> settle(SettlementRequests.of(sale).entries(List.of(sale.id(), -1L))),
                RESOURCE_NOT_FOUND);
        assertThat(settlements()).isEmpty();
    }

    @Test
    void aSettledSaleCannotBeSettledAgainUntilItIsUndone() {
        LedgerEntryDto sale = cardSale(kasa, "100");
        SettlementDto first = settle(SettlementRequests.of(sale));

        assertRejected(() -> settle(SettlementRequests.of(sale)), LEDGER_ALREADY_SETTLED);
        assertRejected(() -> entryService.cancel(sale.id(), new CancelRequest("Yanlış", sale.version())),
                LEDGER_ALREADY_SETTLED);
        undo(first);

        SettlementDto second = settle(SettlementRequests.of(sale));
        assertThat(second.entry().id()).isNotEqualTo(first.entry().id());
        assertThat(settlementService.detail(first.entry().id()).sales()).isEmpty();
    }

    /** Kesinti artandan bulunduğu için, değişen satış tutarı sessizce kesintiye yazılırdı. */
    @Test
    void aSaleChangedAfterTheListWasReadIsRejected() {
        LedgerRequests request = sale(kasa, CARD).bank(bank.getId()).amount("10000");
        LedgerEntryDto seen = create(request);
        entryService.update(seen.id(), request.amount("11000").version(seen.version()).build());

        assertRejected(() -> settle(SettlementRequests.of(seen).net("9800")), LEDGER_STALE);

        assertThat(settlements()).isEmpty();
        assertThat(settlementService.pending()).singleElement()
                .satisfies(waiting -> assertThat(waiting.total()).isEqualByComparingTo("11000"));
    }

    @Test
    void salesFromClosedDaysCanBeSettled() {
        LedgerEntryDto sale = cardSale(kasa, "100", YESTERDAY);
        closingService.close(new DayClosingRequest(kasa.getId(), TODAY, BigDecimal.ZERO, BigDecimal.ZERO));

        SettlementDto settled = settle(SettlementRequests.of(sale));

        assertThat(settled.sales()).singleElement().satisfies(linked -> assertThat(linked.settled()).isTrue());
        assertThat(undo(settled).entry().cancelledAt()).isNotNull();
    }

    @Test
    void requiresManageInEveryBranch() {
        LedgerEntryDto own = cardSale(kasa, "100");
        LedgerEntryDto other = cardSale(subeKasa, "50");
        grant("mudur", merkez, MANAGE);
        BranchGrant onSube = grant("mudur", sube, VIEW);
        login("mudur", "FINANCE");

        assertRejected(() -> settle(SettlementRequests.of(own, other)), UNAUTHORIZED_ACTION);
        assertThat(settlements()).isEmpty();

        login("admin", "ADMIN");
        SettlementDto settled = settle(SettlementRequests.of(own, other));
        login("mudur", "FINANCE");
        assertThat(settlementService.detail(settled.entry().id()).cancellable()).isFalse();
        assertRejected(() -> undo(settled), UNAUTHORIZED_ACTION);

        onSube.setLevel(MANAGE);
        branchGrantRepository.saveAndFlush(onSube);
        assertThat(settlementService.detail(settled.entry().id()).cancellable()).isTrue();
        assertThat(undo(settled).sales()).hasSize(2);
    }

    /** Hata kodu, görünmeyen mağazada böyle bir kayıt olduğunu bile söylememeli. */
    @Test
    void salesOfAnInvisibleBranchLookMissingWhateverTheirState() {
        LedgerEntryDto own = cardSale(kasa, "100");
        LedgerEntryDto settledElsewhere = cardSale(subeKasa, "50");
        LedgerEntryDto cash = create(sale(subeKasa, CASH));
        settle(SettlementRequests.of(settledElsewhere));
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");

        assertRejected(() -> settle(SettlementRequests.of(own, settledElsewhere)), RESOURCE_NOT_FOUND);
        assertRejected(() -> settle(SettlementRequests.of(own, cash)), RESOURCE_NOT_FOUND);
    }

    @Test
    void openingReceivableIsAdminOnlyAndNotASale() {
        LedgerEntryDto sale = cardSale(kasa, "1000");
        LedgerEntryDto receivable = receivable("5000");
        grant("mudur", merkez, MANAGE);

        assertThat(settlementService.pending()).singleElement().satisfies(waiting -> {
            assertThat(waiting.total()).isEqualByComparingTo("6000");
            assertThat(waiting.entries()).extracting(LedgerEntryDto::type).containsExactly(SALE, OPENING_RECEIVABLE);
        });
        login("mudur", "FINANCE");
        assertThat(settlementService.pending()).singleElement().satisfies(waiting -> {
            assertThat(waiting.total()).isEqualByComparingTo("1000");
            assertThat(waiting.entries()).extracting(LedgerEntryDto::id).containsExactly(sale.id());
        });
        assertRejected(() -> settle(SettlementRequests.of(sale, receivable)), RESOURCE_NOT_FOUND);

        login("admin", "ADMIN");
        assertThat(settle(SettlementRequests.of(sale, receivable)).gross()).isEqualByComparingTo("6000");
    }

    /** Devreden alacağın mağazası yoktur; mağazalara bakan bir denetim onu atlayabilirdi. */
    @Test
    void aSettlementWithAnOpeningReceivableIsHiddenFromEveryoneButTheAdmin() {
        SettlementDto mixed = settle(SettlementRequests.of(cardSale(kasa, "1000"), receivable("5000")));
        SettlementDto onlyReceivable = settle(SettlementRequests.of(receivable("300")));
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");

        for (SettlementDto hidden : List.of(mixed, onlyReceivable)) {
            assertRejected(() -> settlementService.detail(hidden.entry().id()), RESOURCE_NOT_FOUND);
            assertRejected(() -> undo(hidden), RESOURCE_NOT_FOUND);
        }
        login("admin", "ADMIN");
        assertThat(settlementService.detail(mixed.entry().id()).cancellable()).isTrue();
    }

    @Test
    void detailIsHiddenWithoutAllBranches() {
        LedgerEntryDto own = cardSale(kasa, "100");
        SettlementDto settled = settle(SettlementRequests.of(own, cardSale(subeKasa, "50")));
        grant("izleyen", merkez, VIEW);
        login("izleyen", "FINANCE");

        assertRejected(() -> settlementService.detail(settled.entry().id()), RESOURCE_NOT_FOUND);
        assertThat(entryMapper.toDto(ledgerEntryRepository.findById(own.id()).orElseThrow()).settled()).isTrue();

        grant("izleyen", sube, VIEW);
        assertThat(settlementService.detail(settled.entry().id())).satisfies(seen -> {
            assertThat(seen.sales()).hasSize(2);
            assertThat(seen.cancellable()).isFalse();
        });
        login("yabanci", "FINANCE");
        assertRejected(() -> settlementService.detail(settled.entry().id()), RESOURCE_NOT_FOUND);
    }

    @Test
    void onlyASettlementHasASettlementDetail() {
        LedgerEntryDto sale = cardSale(kasa, "100");

        assertRejected(() -> settlementService.detail(sale.id()), RESOURCE_NOT_FOUND);
        assertRejected(() -> settlementService.cancel(sale.id(), new CancelRequest("Yanlış", sale.version())),
                RESOURCE_NOT_FOUND);
    }

    /** Bağlı satışı kalmayan ödeme için "bütün satışları görünür" demek herkese doğru olurdu. */
    @Test
    void aCancelledSettlementIsAdminOnly() {
        SettlementDto ofSube = settle(SettlementRequests.of(cardSale(subeKasa, "50")));
        undo(ofSube);
        LedgerEntryDto ownSale = cardSale(kasa, "100");
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");

        assertRejected(() -> settlementService.detail(ofSube.entry().id()), RESOURCE_NOT_FOUND);
        SettlementDto own = settle(SettlementRequests.of(ownSale));
        assertThat(undo(own).entry().cancelledBy()).isEqualTo("mudur");
        assertRejected(() -> settlementService.detail(own.entry().id()), RESOURCE_NOT_FOUND);

        login("admin", "ADMIN");
        assertThat(settlementService.detail(own.entry().id())).satisfies(seen -> {
            assertThat(seen.gross()).isEqualByComparingTo("100");
            assertThat(seen.sales()).isEmpty();
            assertThat(seen.cancellable()).isFalse();
        });
    }

    @Test
    void cancelNeedsAReasonAndTheCurrentVersionAndHappensOnce() {
        SettlementDto settled = settle(SettlementRequests.of(cardSale(kasa, "100")));
        Long id = settled.entry().id();
        Long version = settled.entry().version();

        assertRejected(() -> settlementService.cancel(id, new CancelRequest("  ", version)), REQUIRED_FIELD_MISSING);
        assertRejected(() -> settlementService.cancel(id, new CancelRequest("Yanlış", version + 1)), LEDGER_STALE);
        assertRejected(() -> settlementService.cancel(id, new CancelRequest("Yanlış", null)), LEDGER_STALE);
        SettlementDto undone = undo(settled);

        assertRejected(() -> undo(undone), INVALID_VALUE);
        assertThat(entryService.history(id)).hasSize(1);
    }

    @Test
    void aRepeatedRequestReturnsTheFirstSettlement() {
        SettlementRequests request = SettlementRequests.of(cardSale(kasa, "100")).net("98");
        SettlementDto first = settle(request);

        SettlementDto again = settle(request.gross("5").net("1"));

        assertThat(again).isEqualTo(first);
        assertThat(settlements()).hasSize(1);
    }

    @Test
    void aRepeatedRequestDoesNotLeakTheSettlementAfterTheGrantIsRemoved() {
        SettlementRequests request = SettlementRequests.of(cardSale(kasa, "100"));
        BranchGrant grant = grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");
        settle(request);
        branchGrantRepository.delete(grant);

        assertRejected(() -> settle(request), RESOURCE_NOT_FOUND);
    }

    @Test
    void aRequestIdOfAnotherKindOfEntryIsRejected() {
        UUID used = UUID.randomUUID();
        LedgerEntryDto sale = create(sale(kasa, CARD).bank(bank.getId()).requestId(used));

        assertRejected(() -> settle(SettlementRequests.of(sale).requestId(used)), INVALID_VALUE);
        assertThat(settlements()).isEmpty();
    }

    @Test
    void theRequestIdOfASettlementIsRejectedForAnOrdinaryEntry() {
        UUID used = UUID.randomUUID();
        settle(SettlementRequests.of(cardSale(kasa, "100")).requestId(used));

        assertRejected(() -> create(sale(kasa, CASH).requestId(used)), INVALID_VALUE);
        assertThat(ledgerEntryRepository.findAll()).hasSize(2);
    }

    /** Ödeme okunduktan sonra, satışları okunmadan geri alınmış olabilir. */
    @Test
    void aSettlementReadWithoutItsSalesIsNotCancellable() {
        SettlementDto settled = settle(SettlementRequests.of(cardSale(kasa, "100")));
        LedgerEntry sale = ledgerEntryRepository.findById(settled.sales().get(0).id()).orElseThrow();
        sale.setSettlement(null);
        ledgerEntryRepository.saveAndFlush(sale);

        SettlementDto read = settlementService.detail(settled.entry().id());

        assertThat(read.entry().cancelledAt()).isNull();
        assertThat(read.cancellable()).isFalse();
    }

    /** Banka bırakılsa da bekleyen parası yatar; yoksa satışlar sonsuza dek bekler görünürdü. */
    @Test
    void aDeactivatedBankIsStillListedAndSettled() {
        LedgerEntryDto sale = cardSale(kasa, "10000");
        bank.setActive(false);
        bankRepository.saveAndFlush(bank);

        assertThat(settlementService.pending()).extracting(PendingBankDto::bankId).containsExactly(bank.getId());
        assertThat(settle(SettlementRequests.of(sale).net("9800")).entry().bankId()).isEqualTo(bank.getId());
    }

    @Test
    void pendingListsOnlyWaitingCardSalesByBankFromTheOldest() {
        LedgerEntryDto today = cardSale(kasa, "100");
        LedgerEntryDto yesterday = cardSale(subeKasa, "50", YESTERDAY);
        Bank otherBank = bank("Başka Banka");
        LedgerEntryDto elsewhere = create(sale(kasa, CARD).bank(otherBank.getId()).amount("30"));
        create(sale(kasa, CASH));
        create(sale(kasa, TRANSFER).bank(bank.getId()));
        settle(SettlementRequests.of(cardSale(kasa, "70")));
        LedgerEntryDto cancelled = cardSale(kasa, "80");
        entryService.cancel(cancelled.id(), new CancelRequest("Yanlış", cancelled.version()));

        assertThat(settlementService.pending()).satisfiesExactly(
                first -> {
                    assertThat(first.bankName()).isEqualTo("Deneme Bankası");
                    assertThat(first.total().toPlainString()).isEqualTo("150.00");
                    assertThat(first.entries()).extracting(LedgerEntryDto::id)
                            .containsExactly(yesterday.id(), today.id());
                },
                second -> {
                    assertThat(second.bankId()).isEqualTo(otherBank.getId());
                    assertThat(second.entries()).extracting(LedgerEntryDto::id).containsExactly(elsewhere.id());
                });

        grant("izleyen", sube, VIEW);
        login("izleyen", "FINANCE");
        assertThat(settlementService.pending()).singleElement()
                .satisfies(waiting -> assertThat(waiting.total()).isEqualByComparingTo("50"));
        login("yabanci", "FINANCE");
        assertThat(settlementService.pending()).isEmpty();
    }

    @Test
    void historyOpensForWhoeverMaySeeTheSettlement() {
        LedgerEntryDto first = cardSale(kasa, "100");
        LedgerEntryDto second = cardSale(subeKasa, "50");
        SettlementDto settled = settle(SettlementRequests.of(first, second).net("140").refund("4"));
        Long id = settled.entry().id();
        grant("mudur", merkez, MANAGE);
        grant("mudur", sube, MANAGE);
        grant("izleyen", merkez, VIEW);

        login("mudur", "FINANCE");
        assertThat(entryService.history(id)).isEmpty();
        login("izleyen", "FINANCE");
        assertRejected(() -> entryService.history(id), RESOURCE_NOT_FOUND);

        login("mudur", "FINANCE");
        undo(settled);
        assertRejected(() -> entryService.history(id), RESOURCE_NOT_FOUND);

        login("admin", "ADMIN");
        assertThat(entryService.history(id)).singleElement().satisfies(change -> {
            assertThat(change.action()).isEqualTo("CANCEL");
            assertThat(change.changedBy()).isEqualTo("mudur");
            assertThat(change.reason()).isEqualTo("Yanlış tutar");
            assertThat(change.after()).isNull();
            assertThat(change.before().toString()).isEqualTo(("{\"date\":\"2026-12-28\",\"bankId\":%d,"
                    + "\"bankName\":\"Deneme Bankası\",\"netAmount\":140.00,\"commission\":6.00,"
                    + "\"refundDeducted\":4.00,\"entries\":[{\"id\":%d,\"amount\":100.00},"
                    + "{\"id\":%d,\"amount\":50.00}]}").formatted(bank.getId(), first.id(), second.id()));
        });
    }

    @Test
    void aVisibleSettlementCannotBeCancelledAsAnOrdinaryEntry() {
        LedgerEntryDto sale = cardSale(kasa, "100");
        grant("mudur", merkez, MANAGE);
        login("mudur", "FINANCE");
        SettlementDto settled = settle(SettlementRequests.of(sale));

        assertThat(settled.entry().editable()).isFalse();
        assertRejected(() -> entryService.cancel(settled.entry().id(),
                new CancelRequest("Yanlış", settled.entry().version())), INVALID_VALUE);
    }

    private SettlementDto settle(SettlementRequests request) {
        return settlementService.settle(request.build());
    }

    private SettlementDto undo(SettlementDto settled) {
        return settlementService.cancel(settled.entry().id(),
                new CancelRequest("Yanlış tutar", settled.entry().version()));
    }

    private LedgerEntryDto create(LedgerRequests request) {
        return entryService.create(request.build());
    }

    private LedgerEntryDto cardSale(CashRegister register, String amount) {
        return cardSale(register, amount, TODAY);
    }

    private LedgerEntryDto cardSale(CashRegister register, String amount, LocalDate date) {
        return create(sale(register, CARD).bank(bank.getId()).amount(amount).on(date));
    }

    private static LedgerRequests sale(CashRegister register, LedgerPaymentMethod method) {
        return LedgerRequests.of(SALE).register(register.getId()).method(method);
    }

    private LedgerEntryDto receivable(String amount) {
        return create(LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId()).amount(amount));
    }

    private LedgerEntry stored(SettlementDto settled) {
        return ledgerEntryRepository.findById(settled.entry().id()).orElseThrow();
    }

    private List<LedgerEntry> settlements() {
        return ledgerEntryRepository.findAll().stream()
                .filter(entry -> entry.getType() == BANK_SETTLEMENT)
                .toList();
    }

    private Bank bank(String name) {
        Bank created = new Bank();
        created.setName(name);
        return bankRepository.save(created);
    }
}
