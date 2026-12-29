package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.Branch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Set;

public interface BranchRepository extends JpaRepository<Branch, Long> {

    @Query("SELECT b.id FROM Branch b")
    Set<Long> findAllIds();
}
