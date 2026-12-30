package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;

public interface LedgerHistoryRepository extends JpaRepository<LedgerHistory, Long>,
        JpaSpecificationExecutor<LedgerHistory> {

    List<LedgerHistory> findBySubjectTypeAndSubjectIdOrderByChangedAtAscIdAsc(String subjectType, Long subjectId);

    List<LedgerHistory> findBySubjectTypeAndSubjectIdInAndBeforeJsonIsNotNullOrderByChangedAtAscIdAsc(
            String subjectType, Collection<Long> subjectIds);
}
