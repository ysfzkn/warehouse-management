package com.warehouse.service.ledger;

import com.warehouse.entity.User;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.RoleName;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.UserRepository;
import com.warehouse.repository.ledger.BranchGrantRepository;
import com.warehouse.repository.ledger.BranchGrantRepository.BranchLevel;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.CurrentUser;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.warehouse.service.ledger.LedgerChecks.found;

/**
 * Kim hangi mağazada ne yapabilir.
 *
 * <p>Yetkiler token'dan değil her çağrıda veritabanından okunur: yetkisi kaldırılan kişi
 * yeniden giriş yapmayı beklemeden erişimini kaybeder. Yönetici her mağazada
 * {@link LedgerLevel#MANAGE} sayılır.</p>
 */
@Service
@Transactional(readOnly = true)
public class LedgerAccess {

    private final UserRepository userRepository;
    private final BranchRepository branchRepository;
    private final BranchGrantRepository grantRepository;
    private final LedgerEntryRepository entryRepository;

    public LedgerAccess(UserRepository userRepository, BranchRepository branchRepository,
                        BranchGrantRepository grantRepository, LedgerEntryRepository entryRepository) {
        this.userRepository = userRepository;
        this.branchRepository = branchRepository;
        this.grantRepository = grantRepository;
        this.entryRepository = entryRepository;
    }

    public boolean isAdmin() {
        return RoleName.ADMIN.name().equals(CurrentUser.getRole());
    }

    public Set<Long> visibleBranchIds() {
        if (isAdmin()) {
            return branchRepository.findAllIds();
        }
        return currentGrants().stream()
                .map(grant -> grant.getBranch().getId())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** İsteyen kişinin şu anki yetkisiyle gördüğü hareketler. */
    public Specification<LedgerEntry> visibleEntries() {
        return LedgerSpecifications.visibleTo(visibleBranchIds(), isAdmin());
    }

    /** Görünmeyen hareket "bulunamadı" der; olmayan kayıtla aynı cevap. */
    public LedgerEntry visibleEntry(Long id) {
        return found(entryRepository.findOne(visibleEntries().and(LedgerSpecifications.withIds(Set.of(id)))));
    }

    /** Görünen her mağaza ve oradaki seviye, tek sorguda. */
    public Map<Long, LedgerLevel> levels() {
        if (isAdmin()) {
            return branchRepository.findAllIds().stream()
                    .collect(Collectors.toUnmodifiableMap(id -> id, id -> LedgerLevel.MANAGE));
        }
        return currentUserId().map(grantRepository::findLevels).orElseGet(List::of).stream()
                .collect(Collectors.toUnmodifiableMap(BranchLevel::getBranchId, BranchLevel::getLevel));
    }

    public Optional<LedgerLevel> levelFor(Long branchId) {
        if (isAdmin()) {
            return Optional.of(LedgerLevel.MANAGE);
        }
        return currentUserId()
                .flatMap(userId -> grantRepository.findLevel(userId, branchId));
    }

    /**
     * Görünmeyen mağaza "bulunamadı" der, görünen ama seviyesi yetmeyen "yetkiniz yok" der:
     * yetkisiz kişi bir kaydın var olup olmadığını öğrenemez.
     */
    public void require(Long branchId, LedgerLevel min) {
        LedgerLevel level = levelFor(branchId)
                .orElseThrow(() -> new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!level.covers(min)) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION);
        }
    }

    public void requireAdmin() {
        if (!isAdmin()) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION);
        }
    }

    /** Günlük menüsünün gösterilip gösterilmeyeceği. */
    public boolean hasAnyAccess() {
        return isAdmin() || !currentGrants().isEmpty();
    }

    private List<BranchGrant> currentGrants() {
        return currentUserId().map(grantRepository::findByUserId).orElseGet(List::of);
    }

    private Optional<Long> currentUserId() {
        return userRepository.findByUsername(CurrentUser.usernameOrSystem()).map(User::getId);
    }
}
