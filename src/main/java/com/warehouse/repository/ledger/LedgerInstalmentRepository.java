package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerInstalment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface LedgerInstalmentRepository extends JpaRepository<LedgerInstalment, Long> {

    List<LedgerInstalment> findByPlanIdOrderBySeq(Long planId);

    List<LedgerInstalment> findByPlanIdInOrderByPlanIdAscSeqAsc(Collection<Long> planIds);
}
