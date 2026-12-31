package com.warehouse.ledger;

import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.RegisterDto;
import com.warehouse.dto.ledger.RegisterMoveRequest;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.LedgerEntryService;
import com.warehouse.service.ledger.LedgerHistoryService;
import com.warehouse.service.ledger.RegisterMoveService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.exception.ErrorCode.DUPLICATE_KEY;
import static com.warehouse.exception.ErrorCode.INVALID_VALUE;
import static com.warehouse.exception.ErrorCode.LEDGER_STALE;
import static com.warehouse.exception.ErrorCode.REQUIRED_FIELD_MISSING;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static com.warehouse.ledger.LedgerAssertions.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

/** Taşıma parayı ne kaybetmeli ne çoğaltmalı; geçmişin hangi mağazada kaldığı seçilen gibi olmalı. */
class RegisterMoveServiceTest extends LedgerTestBase {

    @Autowired
    private RegisterMoveService moveService;
    @Autowired
    private LedgerEntryService entryService;
    @Autowired
    private DayClosingService closingService;
    @Autowired
    private CashBalanceService cashBalance;
    @Autowired
    private LedgerHistoryService historyService;
    @Autowired
    private LedgerEntryRepository entryRepository;
    @Autowired
    private EntityManager entityManager;

    private Branch merkez;
    private Branch sube;
    private CashRegister kasa;
    private Long saleId;

    @BeforeEach
    void registerWithSale() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, new BigDecimal("1000.00"));
        login("admin", "ADMIN");
        LedgerEntryDto sale = entryService.create(LedgerRequests.of(LedgerEntryType.SALE).requestId(UUID.randomUUID())
                .on(TODAY.minusDays(3)).amount("250.50").method(LedgerPaymentMethod.CASH)
                .register(kasa.getId()).build());
        saleId = sale.id();
    }

    @Test
    void keepingHistoryOpensNewRegisterWithTheCashAndRetiresTheOldOne() {
        RegisterDto moved = move(true);

        assertThat(moved.id()).isNotEqualTo(kasa.getId());
        assertThat(moved.branchId()).isEqualTo(sube.getId());
        assertThat(moved.openingDate()).isEqualTo(TODAY);
        assertThat(cash(moved.id())).isEqualByComparingTo("1250.50");
        assertThat(cash(kasa.getId())).isZero();
        assertThat(cashRegisterRepository.findById(kasa.getId()).orElseThrow().isActive()).isFalse();
        assertThat(storeOfSale()).isEqualTo(merkez.getId());
        LedgerEntry transfer = entryRepository.findAll().stream()
                .filter(entry -> kasa.getId().equals(idOf(entry.getRegister()))
                        && entry.getType() == LedgerEntryType.REGISTER_TRANSFER).findFirst().orElseThrow();
        assertThat(transfer.getAmount()).isEqualByComparingTo("1250.50");
        assertThat(transfer.getCounterRegister().getId()).isEqualTo(moved.id());
    }

    @Test
    void movingHistoryChangesTheStoreOfEverythingInTheRegister() {
        RegisterDto moved = move(false);

        assertThat(moved.id()).isEqualTo(kasa.getId());
        assertThat(moved.branchId()).isEqualTo(sube.getId());
        assertThat(moved.active()).isTrue();
        assertThat(cash(kasa.getId())).isEqualByComparingTo("1250.50");
        assertThat(storeOfSale()).isEqualTo(sube.getId());
        assertThat(cashRegisterRepository.findByBranchIdOrderById(merkez.getId())).isEmpty();
    }

    /** V125 öncesinde kart satışı kasayla yazılırdı; "kart ve havale yerinde kalır" onlar için de doğru olmalı. */
    @Test
    void oldCardSaleWrittenWithTheRegisterStaysInItsStore() {
        LedgerEntry card = new LedgerEntry();
        card.setType(LedgerEntryType.SALE);
        card.setMethod(LedgerPaymentMethod.CARD);
        card.setEntryDate(TODAY);
        card.setAmount(new BigDecimal("90.00"));
        card.setRegister(kasa);
        card.setCreatedBy("admin");
        card.setCreatedAt(TODAY.atTime(9, 0));
        card.setSearchText("");
        Long cardId = entryRepository.saveAndFlush(card).getId();

        move(false);

        entityManager.flush();
        entityManager.clear();
        assertThat(entryRepository.findById(cardId).orElseThrow().ownerBranch().getId()).isEqualTo(merkez.getId());
        assertThat(storeOfSale()).isEqualTo(sube.getId());
    }

    @Test
    void cashOfAPassiveStoreIsNotTransferred() {
        merkez.setActive(false);
        branchRepository.saveAndFlush(merkez);

        assertRejected(() -> move(true), INVALID_VALUE);
        assertThat(cashRegisterRepository.findByBranchIdOrderById(sube.getId())).isEmpty();
        assertThat(move(false).branchId()).isEqualTo(sube.getId());
    }

    @Test
    void bothWaysAreRecordedInHistory() {
        RegisterDto moved = move(false);

        assertThat(historyService.list(LedgerHistoryService.REGISTER, kasa.getId())).last().satisfies(change -> {
            assertThat(change.action()).isEqualTo(LedgerHistoryService.MOVE);
            assertThat(change.changedBy()).isEqualTo("admin");
            assertThat(change.before().path("branchName").asText()).isEqualTo("Merkez");
            assertThat(change.after().path("branchName").asText()).isEqualTo("Şube");
        });
        moveService.move(moved.id(), new RegisterMoveRequest(merkez.getId(), "Geri dönen", true, moved.version()));
        assertThat(historyService.list(LedgerHistoryService.REGISTER, kasa.getId())).last()
                .satisfies(change -> assertThat(change.after().path("name").asText()).isEqualTo("Geri dönen"));
    }

    @Test
    void emptyRegisterMovesWithoutTransferEvenIfTodayIsClosed() {
        CashRegister empty = register(branch("Depo"), BigDecimal.ZERO);
        close(empty, "0.00");

        moveService.move(empty.getId(), new RegisterMoveRequest(sube.getId(), "Boş", true, versionOf(empty)));

        assertThat(entryRepository.findAll()).noneMatch(entry -> empty.getId().equals(idOf(entry.getRegister())));
    }

    @Test
    void cashOfAClosedDayCannotBeTransferredButHistoryCanStillMove() {
        close(kasa, "1250.50");

        assertRejected(() -> move(true), INVALID_VALUE);
        assertThat(cashRegisterRepository.findByBranchIdOrderById(sube.getId())).isEmpty();
        assertThat(move(false).branchId()).isEqualTo(sube.getId());
    }

    @Test
    void onlyAdminMoves() {
        grant("ayse", merkez, MANAGE);
        grant("ayse", sube, MANAGE);
        login("ayse", "FINANCE");
        assertRejected(() -> move(true), UNAUTHORIZED_ACTION);
        login("yabanci", "FINANCE");
        assertRejected(() -> move(true), RESOURCE_NOT_FOUND);
    }

    @Test
    void refusesWrongTargetsNamesAndOldVersions() {
        CashRegister taken = register(sube, BigDecimal.ZERO);
        Branch closed = branch("Kapalı");
        closed.setActive(false);
        branchRepository.saveAndFlush(closed);

        for (boolean keep : List.of(true, false)) {
            assertRejected(() -> move(sube, taken.getName().toUpperCase(), keep, versionOf(kasa)), DUPLICATE_KEY);
            assertRejected(() -> move(merkez, "Yeni", keep, versionOf(kasa)), INVALID_VALUE);
            assertRejected(() -> move(closed, "Yeni", keep, versionOf(kasa)), INVALID_VALUE);
            assertRejected(() -> move(sube, "Yeni", keep, versionOf(kasa) + 1), LEDGER_STALE);
        }
        assertRejected(() -> move(sube, "Yeni", null, versionOf(kasa)), REQUIRED_FIELD_MISSING);
        kasa.setActive(false);
        cashRegisterRepository.saveAndFlush(kasa);
        assertRejected(() -> move(false), INVALID_VALUE);
    }

    private RegisterDto move(boolean keepHistory) {
        return move(sube, "Taşınan kasa", keepHistory, versionOf(kasa));
    }

    private RegisterDto move(Branch target, String name, Boolean keepHistory, Long version) {
        return moveService.move(kasa.getId(), new RegisterMoveRequest(target.getId(), name, keepHistory, version));
    }

    private void close(CashRegister register, String cash) {
        closingService.close(new DayClosingRequest(register.getId(), TODAY, new BigDecimal(cash), new BigDecimal(cash)));
    }

    private Long versionOf(CashRegister register) {
        return cashRegisterRepository.findById(register.getId()).orElseThrow().getVersion();
    }

    private BigDecimal cash(Long registerId) {
        return cashBalance.balance(registerId, TODAY);
    }

    private Long storeOfSale() {
        return entryRepository.findById(saleId).orElseThrow().ownerBranch().getId();
    }

    private static Long idOf(CashRegister register) {
        return register == null ? null : register.getId();
    }
}
