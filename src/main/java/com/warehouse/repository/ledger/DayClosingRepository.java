package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.DayClosing;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface DayClosingRepository extends JpaRepository<DayClosing, Long> {

    boolean existsByRegisterId(Long registerId);

    /** Geri açılmış olanlar dahil, en az bir kez kapatılmış kasalar. */
    @Query("SELECT DISTINCT c.register.id FROM DayClosing c")
    Set<Long> findClosedRegisterIds();

    /** Kasa başına geri açılmamış en son kapanışın günü; hiç kapanışı olmayan kasa dönmez. */
    @Query("SELECT c.register.id AS registerId, MAX(c.closingDate) AS closingDate FROM DayClosing c "
            + "WHERE c.register.id IN :registerIds AND c.reopenedAt IS NULL GROUP BY c.register.id")
    List<LastClosing> findLockedThrough(@Param("registerIds") Collection<Long> registerIds);

    /** O günün geri açılmamış kapanışları; kasa başına en çok bir tane olur. */
    @Query("SELECT c FROM DayClosing c "
            + "WHERE c.register.id IN :registerIds AND c.closingDate = :date AND c.reopenedAt IS NULL")
    List<DayClosing> findValidOn(@Param("registerIds") Collection<Long> registerIds, @Param("date") LocalDate date);

    /** Kasanın o günden başlayan geçerli kapanışları, eskiden yeniye. */
    List<DayClosing> findByRegisterIdAndReopenedAtIsNullAndClosingDateGreaterThanEqualOrderByClosingDate(
            Long registerId, LocalDate from);

    interface LastClosing {
        Long getRegisterId();

        LocalDate getClosingDate();
    }
}
