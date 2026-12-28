package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long>,
        JpaSpecificationExecutor<LedgerEntry>, LedgerEntryAggregates {

    /** Ekrana giden adlar aynı sorguda gelir; satır başına sorgu atılmaz. */
    @Override
    @EntityGraph(attributePaths = {"register.branch", "counterRegister.branch", "bank", "category"})
    List<LedgerEntry> findAll(Specification<LedgerEntry> specification, Sort sort);

    /** {@link #findAll(Specification, Sort)} gibi, adlarıyla birlikte. */
    @Override
    @EntityGraph(attributePaths = {"register.branch", "counterRegister.branch", "bank", "category"})
    Page<LedgerEntry> findAll(Specification<LedgerEntry> specification, Pageable pageable);

    /** Banka ödemesinin kapattığı satışlar, eskiden yeniye. */
    @EntityGraph(attributePaths = {"register.branch", "bank"})
    List<LedgerEntry> findBySettlementIdOrderByEntryDateAscIdAsc(Long settlementId);

    /** İptaller dahil: hiçbir satır kasanın açılışından önceye düşmemeli. */
    @Query("SELECT MIN(e.entryDate) FROM LedgerEntry e "
            + "WHERE e.register.id = :registerId OR e.counterRegister.id = :registerId")
    Optional<LocalDate> findFirstDateOfRegister(@Param("registerId") Long registerId);

    Optional<LedgerEntry> findByCreatedByAndRequestId(String createdBy, UUID requestId);

    /** Bir gün kapanışının geçerli kasa farkı hareketi; sayım tuttuysa yoktur. */
    Optional<LedgerEntry> findByClosingIdAndCancelledAtIsNull(Long closingId);

    /**
     * Kasanın nakdinde her günün net değişimi, eskiden yeniye. İptaller ile kartla ve havaleyle
     * yapılanlar sayılmaz; kasaya giren aktarım artı, diğerleri türün yönündedir.
     */
    @Query("SELECT e.entryDate AS entryDate, "
            + "SUM(CASE WHEN e.counterRegister.id = :registerId THEN e.amount "
            + "         WHEN e.type IN :inflows THEN e.amount ELSE -e.amount END) AS net "
            + "FROM LedgerEntry e "
            + "WHERE e.cancelledAt IS NULL AND (e.counterRegister.id = :registerId "
            + "  OR (e.register.id = :registerId AND e.type IN :cashTypes "
            + "      AND (e.method IS NULL OR e.method = :cash))) "
            + "GROUP BY e.entryDate ORDER BY e.entryDate")
    List<DailyNet> findDailyCashNets(@Param("registerId") Long registerId,
                                     @Param("cashTypes") Collection<LedgerEntryType> cashTypes,
                                     @Param("inflows") Collection<LedgerEntryType> inflows,
                                     @Param("cash") LedgerPaymentMethod cash);

    /** Kasadan o gün nakit çıkaran kayıtlar, en son girilen başta. */
    @Query("SELECT e FROM LedgerEntry e WHERE e.register.id = :registerId AND e.entryDate = :date "
            + "AND e.cancelledAt IS NULL AND e.type IN :outflows AND (e.method IS NULL OR e.method = :cash) "
            + "ORDER BY e.id DESC")
    List<LedgerEntry> findCashOuts(@Param("registerId") Long registerId, @Param("date") LocalDate date,
                                   @Param("outflows") Collection<LedgerEntryType> outflows,
                                   @Param("cash") LedgerPaymentMethod cash, Pageable pageable);

    /** Bir günün net nakit değişimi. */
    interface DailyNet {
        LocalDate getEntryDate();

        BigDecimal getNet();
    }
}
