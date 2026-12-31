package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.dto.ledger.RegisterDto;
import com.warehouse.dto.ledger.RegisterMoveRequest;
import com.warehouse.dto.ledger.RegisterRequest;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.required;

/**
 * Kasayı başka mağazaya taşır; yalnızca yönetici.
 *
 * <p>Kasalı hareketin ve gün kapanışının mağazası kasasından okunur. Bu yüzden iki yol vardır:
 * geçmiş yerinde kalacaksa yeni mağazada bir kasa açılır, içindeki para aktarılır ve eskisi pasife
 * alınır; geçmiş de gidecekse kasanın mağazası değişir. Kart ve havale kayıtları kasaya bağlı
 * değildir, ikisinde de yerinde kalır.</p>
 */
@Service
public class RegisterMoveService {

    private static final String TRANSFER_DESCRIPTION = "Kasa başka mağazaya taşındı";

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final CashBalanceService cashBalance;
    private final LedgerSetupService setup;
    private final LedgerEntryService entries;
    private final LedgerHistoryService history;
    private final BranchRepository branchRepository;
    private final CashRegisterRepository registerRepository;

    public RegisterMoveService(LedgerAccess access, LedgerClock clock, CashBalanceService cashBalance,
                               LedgerSetupService setup, LedgerEntryService entries, LedgerHistoryService history,
                               BranchRepository branchRepository, CashRegisterRepository registerRepository) {
        this.access = access;
        this.clock = clock;
        this.cashBalance = cashBalance;
        this.setup = setup;
        this.entries = entries;
        this.history = history;
        this.branchRepository = branchRepository;
        this.registerRepository = registerRepository;
    }

    /** @return kasanın yeni mağazadaki hâli; geçmiş yerinde kaldıysa yeni açılan kasa */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RegisterDto move(Long id, RegisterMoveRequest request) {
        CashRegister register = found(registerRepository.findById(id));
        access.require(register.getBranch().getId(), LedgerLevel.VIEW);
        access.requireAdmin();
        Branch target = found(branchRepository.findById(required(request.branchId(), "Mağaza")));
        boolean keepHistory = required(request.keepHistory(), "Eski kayıtlar");

        // Taşınırken girilen bir hareket, aktarılan tutarın dışında kalmamalı.
        cashBalance.lock(id);
        if (!register.getVersion().equals(request.version())) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_STALE);
        }
        if (!register.isActive()) {
            throw invalid("Pasif kasa taşınamaz. Önce kasayı etkinleştirin.");
        }
        if (target.getId().equals(register.getBranch().getId())) {
            throw invalid("Kasa zaten bu mağazada. Başka bir mağaza seçin.");
        }
        if (!target.isActive()) {
            throw invalid("Kasa pasif mağazaya taşınamaz. Etkin bir mağaza seçin.");
        }

        Place before = Place.of(register);
        RegisterDto moved = keepHistory ? replace(register, target, request.name())
                : setup.changeBranch(register, target, request.name());
        history.record(LedgerHistoryService.REGISTER, id, LedgerHistoryService.MOVE, null, before,
                new Place(moved.id(), moved.name(), target.getId(), target.getName()));
        return moved;
    }

    /** Eski kasa geçmişiyle kalır; parası bugünün tarihiyle yeni kasaya aktarılır. */
    private RegisterDto replace(CashRegister old, Branch target, String name) {
        LocalDate today = clock.today();
        BigDecimal cash = cashBalance.balance(old.getId(), today);
        if (cash.signum() != 0 && cashBalance.isLocked(old.getId(), today)) {
            throw invalid("Kasanın bugünü kapalı, içindeki para aktarılamaz. Bugünü yeniden açın ya da "
                    + "kasayı yarın taşıyın.");
        }
        if (cash.signum() != 0 && !old.getBranch().isActive()) {
            throw invalid("Kasanın şimdiki mağazası pasif, içindeki para aktarılamaz. Önce o mağazayı "
                    + "etkinleştirin.");
        }
        RegisterDto opened = setup.createRegister(
                new RegisterRequest(target.getId(), name, BigDecimal.ZERO, today, true, null));
        if (cash.signum() != 0) {
            entries.create(new LedgerEntryRequest(UUID.randomUUID(), LedgerEntryType.REGISTER_TRANSFER, today, cash,
                    null, old.getId(), opened.id(), null, null, TRANSFER_DESCRIPTION, null, null, null, null,
                    null, null, null, null, null));
        }
        setup.updateRegister(old.getId(), new RegisterRequest(null, old.getName(), old.getOpeningCash(),
                old.getOpeningDate(), false, old.getVersion()));
        return opened;
    }

    private record Place(Long registerId, String name, Long branchId, String branchName) {

        static Place of(CashRegister register) {
            return new Place(register.getId(), register.getName(), register.getBranch().getId(),
                    register.getBranch().getName());
        }
    }
}
