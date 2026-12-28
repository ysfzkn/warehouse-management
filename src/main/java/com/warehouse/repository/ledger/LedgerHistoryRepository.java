package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerHistory;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerHistoryRepository extends JpaRepository<LedgerHistory, Long> {
}
