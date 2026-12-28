package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.BranchGrant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BranchGrantRepository extends JpaRepository<BranchGrant, Long> {

    List<BranchGrant> findByUserId(Long userId);

    Optional<BranchGrant> findByUserIdAndBranchId(Long userId, Long branchId);

    void deleteByUserId(Long userId);
}
