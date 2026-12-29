package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LedgerHistoryRepository extends JpaRepository<LedgerHistory, Long> {

    List<LedgerHistory> findBySubjectTypeAndSubjectIdOrderByChangedAtAscIdAsc(String subjectType, Long subjectId);
}
