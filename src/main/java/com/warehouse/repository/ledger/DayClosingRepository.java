package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.DayClosing;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

public interface DayClosingRepository extends JpaRepository<DayClosing, Long> {

    boolean existsByRegisterId(Long registerId);

    /** Geri açılmış olanlar dahil, en az bir kez kapatılmış kasalar. */
    @Query("SELECT DISTINCT c.register.id FROM DayClosing c")
    Set<Long> findClosedRegisterIds();

    /** Geri açılmamış en son kapanışın günü. */
    @Query("SELECT MAX(c.closingDate) FROM DayClosing c WHERE c.register.id = :registerId AND c.reopenedAt IS NULL")
    Optional<LocalDate> findLockedThrough(@Param("registerId") Long registerId);
}
