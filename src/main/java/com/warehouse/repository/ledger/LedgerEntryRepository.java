package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /** İptaller dahil: hiçbir satır kasanın açılışından önceye düşmemeli. */
    @Query("SELECT MIN(e.entryDate) FROM LedgerEntry e "
            + "WHERE e.register.id = :registerId OR e.counterRegister.id = :registerId")
    Optional<LocalDate> findFirstDateOfRegister(@Param("registerId") Long registerId);
}
