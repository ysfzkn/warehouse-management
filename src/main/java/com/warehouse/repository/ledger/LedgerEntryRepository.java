package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

    /** {@code e} hareketi {@code r} kasasının nakdini değiştirir: iptal ve bankadan geçen para değiştirmez. */
    String CHANGES_CASH_OF_REGISTER = "e.cancelledAt IS NULL AND (e.counterRegister.id = r.id "
            + "  OR (e.register.id = r.id AND e.type IN :cashTypes AND (e.method IS NULL OR e.method = :cash)))";
    /** Bu değişimlerin toplamı; kasaya giren aktarım artı, diğerleri türün yönündedir. */
    String CASH_NET = "SUM(CASE WHEN e.counterRegister.id = r.id THEN e.amount "
            + "         WHEN e.type IN :inflows THEN e.amount ELSE -e.amount END)";

    /**
     * V125 öncesinde kart ve havale kaydı da kasayla yazılıyordu. Kasa mağaza değiştirirken bunların
     * mağazası kendi satırlarına geçer ki yerlerinde kalsınlar. Sürüm artar: açık bir düzeltme
     * penceresi satırın eski hâlini geri yazamaz.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE LedgerEntry e SET e.branch = :branch, e.register = NULL, e.version = e.version + 1 "
            + "WHERE e.register = :register AND e.method IN :throughBank")
    void detachFromRegister(@Param("register") CashRegister register, @Param("branch") Branch branch,
                            @Param("throughBank") Collection<LedgerPaymentMethod> throughBank);

    /** Ekrana giden adlar aynı sorguda gelir; satır başına sorgu atılmaz. */
    @Override
    @EntityGraph(attributePaths = {"register.branch", "branch", "counterRegister.branch", "bank", "counterBank",
            "category", "plan.register"})
    List<LedgerEntry> findAll(Specification<LedgerEntry> specification, Sort sort);

    /** {@link #findAll(Specification, Sort)} gibi, adlarıyla birlikte. */
    @Override
    @EntityGraph(attributePaths = {"register.branch", "branch", "counterRegister.branch", "bank", "counterBank",
            "category", "plan.register"})
    Page<LedgerEntry> findAll(Specification<LedgerEntry> specification, Pageable pageable);

    /** Banka ödemesinin kapattığı satışlar, eskiden yeniye. */
    @EntityGraph(attributePaths = {"register.branch", "branch", "bank", "plan.register"})
    List<LedgerEntry> findBySettlementIdOrderByEntryDateAscIdAsc(Long settlementId);

    /**
     * İptaller dahil: hiçbir satır kasanın açılışından önceye düşmemeli. Eskiden kasayla girilmiş
     * kart, havale ve hesap hareketi sayılmaz (LedgerEntry.usesRegister).
     */
    @Query("SELECT MIN(e.entryDate) FROM LedgerEntry e "
            + "WHERE e.counterRegister.id = :registerId OR e.register.id = :registerId "
            + "AND e.type NOT IN (com.warehouse.enums.ledger.LedgerEntryType.BANK_IN, "
            + "com.warehouse.enums.ledger.LedgerEntryType.BANK_OUT) "
            + "AND (e.method IS NULL OR e.method NOT IN (com.warehouse.enums.ledger.LedgerPaymentMethod.CARD, "
            + "com.warehouse.enums.ledger.LedgerPaymentMethod.TRANSFER, "
            + "com.warehouse.enums.ledger.LedgerPaymentMethod.BANK))")
    Optional<LocalDate> findFirstDateOfRegister(@Param("registerId") Long registerId);

    Optional<LedgerEntry> findByCreatedByAndRequestId(String createdBy, UUID requestId);

    /** Bir gün kapanışının geçerli kasa farkı hareketi; sayım tuttuysa yoktur. */
    Optional<LedgerEntry> findByClosingIdAndCancelledAtIsNull(Long closingId);

    /**
     * Kasaların verilen günün sonundaki nakdi. Hareketi olmayan kasa açılış nakdiyle döner.
     * Açılış nakdi de burada okunur; eldeki entity eskimiş olabilir.
     */
    @Query("SELECT r.id AS registerId, r.openingCash + COALESCE(" + CASH_NET + ", 0) AS balance "
            + "FROM CashRegister r LEFT JOIN LedgerEntry e ON e.entryDate <= :date AND " + CHANGES_CASH_OF_REGISTER
            + " WHERE r.id IN :registerIds GROUP BY r.id, r.openingCash")
    List<RegisterBalance> findBalances(@Param("registerIds") Collection<Long> registerIds,
                                       @Param("date") LocalDate date,
                                       @Param("cashTypes") Collection<LedgerEntryType> cashTypes,
                                       @Param("inflows") Collection<LedgerEntryType> inflows,
                                       @Param("cash") LedgerPaymentMethod cash);

    /** Kasanın nakdinde her günün net değişimi, eskiden yeniye. */
    @Query("SELECT e.entryDate AS entryDate, " + CASH_NET + " AS net "
            + "FROM CashRegister r JOIN LedgerEntry e ON " + CHANGES_CASH_OF_REGISTER
            + " WHERE r.id = :registerId GROUP BY e.entryDate ORDER BY e.entryDate")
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

    /** Planın iptal edilmemiş tahsilatları, eskiden yeniye. */
    @EntityGraph(attributePaths = {"register.branch", "branch", "bank", "plan.register"})
    List<LedgerEntry> findByPlanIdAndCancelledAtIsNullOrderByEntryDateAscIdAsc(Long planId);

    /** Planların tahsil edilen toplamı; tahsilatı olmayan plan dönmez. */
    @Query("SELECT c.plan.id AS planId, SUM(c.amount) AS amount FROM LedgerEntry c "
            + "WHERE c.plan.id IN :planIds AND c.cancelledAt IS NULL GROUP BY c.plan.id")
    List<PlanCollected> findCollected(@Param("planIds") Collection<Long> planIds);

    /** Satırları id sırasıyla kilitler; çakışan iki istek birbirini kilitleyemez. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM LedgerEntry e WHERE e.id IN :ids ORDER BY e.id")
    List<LedgerEntry> lockByIds(@Param("ids") Collection<Long> ids);

    /** Banka ödemelerinin kapattığı kayıtların mağazaları; mağazası olmayan kayıtta mağaza boştur. */
    @Query("SELECT DISTINCT e.settlement.id AS settlementId, COALESCE(r.branch.id, b.id) AS branchId "
            + "FROM LedgerEntry e LEFT JOIN e.register r LEFT JOIN e.branch b WHERE e.settlement.id IN :settlementIds")
    List<SettlementBranch> findSettlementBranches(@Param("settlementIds") Collection<Long> settlementIds);

    interface PlanCollected {
        Long getPlanId();

        BigDecimal getAmount();
    }

    interface SettlementBranch {
        Long getSettlementId();

        Long getBranchId();
    }

    interface RegisterBalance {
        Long getRegisterId();

        BigDecimal getBalance();
    }

    /** Bir günün net nakit değişimi. */
    interface DailyNet {
        LocalDate getEntryDate();

        BigDecimal getNet();
    }
}
