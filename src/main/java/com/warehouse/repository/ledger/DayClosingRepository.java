package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.DayClosing;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Set;

public interface DayClosingRepository extends JpaRepository<DayClosing, Long> {

    boolean existsByRegisterId(Long registerId);

    /** Geri açılmış olanlar dahil, en az bir kez kapatılmış kasalar. */
    @Query("SELECT DISTINCT c.register.id FROM DayClosing c")
    Set<Long> findClosedRegisterIds();
}
