package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.enums.ledger.LedgerLevel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BranchGrantRepository extends JpaRepository<BranchGrant, Long> {

    List<BranchGrant> findByUserId(Long userId);

    Optional<BranchGrant> findByUserIdAndBranchId(Long userId, Long branchId);

    void deleteByUserId(Long userId);

    /**
     * Seviyeyi entity yerine değer olarak okur: işlemde daha önce yüklenmiş yetki satırı,
     * başka bir işlemin sonradan düşürdüğü seviyeyi göstermez.
     */
    @Query("SELECT g.level FROM BranchGrant g WHERE g.userId = :userId AND g.branch.id = :branchId")
    Optional<LedgerLevel> findLevel(@Param("userId") Long userId, @Param("branchId") Long branchId);

    /** {@link #findLevel} ile aynı sebeple değer olarak. */
    @Query("SELECT g.branch.id AS branchId, g.level AS level FROM BranchGrant g WHERE g.userId = :userId")
    List<BranchLevel> findLevels(@Param("userId") Long userId);

    interface BranchLevel {
        Long getBranchId();

        LedgerLevel getLevel();
    }
}
