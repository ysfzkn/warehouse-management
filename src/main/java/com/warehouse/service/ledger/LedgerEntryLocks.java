package com.warehouse.service.ledger;

import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository.SettlementBranch;
import com.warehouse.util.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Bir hareketin isteyen kişi tarafından neden düzeltilemeyeceği ve iptal edilemeyeceği. */
@Service
@Transactional(readOnly = true)
public class LedgerEntryLocks {

    private static final String CANCELLED = "Bu kayıt silinmiş.";
    private static final String SETTLED = "Bu satışın parası bankadan yatmış. Önce banka ödemesini geri alın.";
    private static final String COLLECTION_SETTLED =
            "Bu tahsilatın parası bankadan yatmış. Önce banka ödemesini geri alın.";
    private static final String PLAN_HIDDEN =
            "Bu tahsilatın taksit planı, görme yetkiniz olmayan bir mağazada. Yöneticinize başvurun.";
    private static final String DAY_CLOSED = "Bu kasanın günü kapalı. Kaydı mağazayı yöneten kişi değiştirebilir.";
    private static final String COUNT_CLOSED =
            "Bu fark gün sonu sayımından geldi. Değiştirmek için önce günü yeniden açın.";
    private static final String SYSTEM_ENTRY = "Bu kayıt buradan değiştirilemez.";
    private static final String NOT_ALLOWED = "Bu kaydı düzeltme yetkiniz yok.";
    /** Banka ödemesi ve kasa farkı kendi ekranlarından yazılır ve geri alınır. */
    private static final Set<LedgerEntryType> SYSTEM_TYPES = EnumSet.of(
            LedgerEntryType.BANK_SETTLEMENT, LedgerEntryType.COUNT_SURPLUS, LedgerEntryType.COUNT_SHORTAGE);

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;

    public LedgerEntryLocks(LedgerAccess access, CashBalanceService cashBalance, LedgerClock clock,
                            LedgerEntryRepository entryRepository) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.clock = clock;
        this.entryRepository = entryRepository;
    }

    /**
     * Kuralın baktığı bilgiler; şu an veritabanından okunur. Bir listenin bütün satırları için
     * bir kez alınır: sorgu sayısı satır sayısıyla artmaz.
     */
    Facts factsFor(List<LedgerEntry> entries) {
        Set<Long> registerIds = entries.stream()
                .flatMap(entry -> registersOf(entry).stream())
                .map(CashRegister::getId)
                .collect(Collectors.toSet());
        return new Facts(access.isAdmin(), access.levels(), cashBalance.lockedThrough(registerIds),
                settledBranches(entries));
    }

    /**
     * Kaydın düzeltilememesinin ve iptal edilememesinin sebebi; boşsa isteyen kişi ikisini de
     * yapabilir. Sıra önemlidir: kişiye önce kaydın durumu, en son kendi yetkisi söylenir.
     */
    Optional<Lock> lockOf(LedgerEntry entry, Facts facts) {
        if (entry.getCancelledAt() != null) {
            return Optional.of(new Lock(ErrorCode.INVALID_VALUE, CANCELLED));
        }
        if (entry.getSettlement() != null) {
            return Optional.of(new Lock(ErrorCode.LEDGER_ALREADY_SETTLED,
                    entry.getType() == LedgerEntryType.INSTALMENT_COLLECTION ? COLLECTION_SETTLED : SETTLED));
        }
        boolean dayClosed = isDayClosed(entry, facts);
        if (dayClosed && SYSTEM_TYPES.contains(entry.getType())) {
            return Optional.of(new Lock(ErrorCode.LEDGER_DAY_LOCKED, COUNT_CLOSED));
        }
        // Yöneten kişi kapalı günü de düzeltir; gün sonu farkını DayClosingService yeniden hesaplar.
        if (dayClosed && !managesAll(entry, facts.levels())) {
            return Optional.of(new Lock(ErrorCode.LEDGER_DAY_LOCKED, DAY_CLOSED));
        }
        if (SYSTEM_TYPES.contains(entry.getType())) {
            return Optional.of(new Lock(ErrorCode.INVALID_VALUE, SYSTEM_ENTRY));
        }
        if (!seesPlanOf(entry, facts)) {
            return Optional.of(new Lock(ErrorCode.UNAUTHORIZED_ACTION, PLAN_HIDDEN));
        }
        return mayChange(entry, facts.levels()) ? Optional.empty()
                : Optional.of(new Lock(ErrorCode.UNAUTHORIZED_ACTION, NOT_ALLOWED));
    }

    /**
     * Kişi hareketin bütün mağazalarını yönetiyor mu; aktarımda iki yana, banka ödemesinde
     * kapattığı kayıtlara bakılır. Mağazası olmayan hareketi yalnızca yönetici yönetir.
     */
    boolean managesEveryBranch(LedgerEntry entry, Facts facts) {
        if (facts.admin()) {
            return true;
        }
        Collection<Long> branches = entry.getType() == LedgerEntryType.BANK_SETTLEMENT
                ? facts.settledBranches().getOrDefault(entry.getId(), Set.of())
                : branchesOf(entry).stream().map(Branch::getId).toList();
        return !branches.isEmpty()
                && branches.stream().allMatch(branch -> branch != null
                        && facts.levels().get(branch) == LedgerLevel.MANAGE);
    }

    /** Kaydın dokunduğu kasalardan birinin o günü kapanmış mı. */
    static boolean isDayClosed(LedgerEntry entry, Facts facts) {
        return registersOf(entry).stream().anyMatch(register -> CashBalanceService.isLocked(
                facts.lockedThrough().get(register.getId()), entry.getEntryDate()));
    }

    /** Tahsilat başka mağazanın planından olabilir; plan görünmüyorsa müşterisi de verilmez. */
    static boolean seesPlanOf(LedgerEntry entry, Facts facts) {
        return entry.getPlan() == null
                || facts.levels().containsKey(entry.getPlan().ownerBranch().getId());
    }

    /** Yönetici için gerekmez; ötekilerde yalnızca listede banka ödemesi varsa sorulur. */
    private Map<Long, Set<Long>> settledBranches(List<LedgerEntry> entries) {
        Set<Long> settlements = access.isAdmin() ? Set.of() : entries.stream()
                .filter(entry -> entry.getType() == LedgerEntryType.BANK_SETTLEMENT)
                .map(LedgerEntry::getId)
                .collect(Collectors.toSet());
        if (settlements.isEmpty()) {
            return Map.of();
        }
        // Mağazası olmayan kayıt (devreden alacak) boş kimlikle durur; onu yalnızca yönetici yönetir.
        return entryRepository.findSettlementBranches(settlements).stream()
                .collect(Collectors.groupingBy(SettlementBranch::getSettlementId,
                        Collectors.mapping(SettlementBranch::getBranchId, Collectors.toCollection(HashSet::new))));
    }

    /** Kaydın mağazaları: hiç, bir ya da aktarımda iki. */
    static List<Branch> branchesOf(LedgerEntry entry) {
        CashRegister counter = entry.getCounterRegister();
        return Stream.of(Optional.ofNullable(entry.ownerBranch()),
                Optional.ofNullable(counter).map(CashRegister::getBranch)).flatMap(Optional::stream).toList();
    }

    /** Kaydın dokunduğu kasalar: hiç, bir ya da aktarımda iki. Kart ve havale kasaya dokunmaz. */
    static List<CashRegister> registersOf(LedgerEntry entry) {
        if (!entry.usesRegister()) {
            return List.of();
        }
        return Stream.of(entry.getRegister(), entry.getCounterRegister()).filter(Objects::nonNull).toList();
    }

    /**
     * Yönetme yetkisi olmayan kişi yalnızca bugün kendi girdiği, bugünün tarihini taşıyan kaydı
     * değiştirir. Aktarımda iki mağazaya da bakılır; mağazası olmayanı yalnızca yönetici, devreden
     * taksidi yalnızca mağazayı yöneten değiştirir.
     */
    private boolean mayChange(LedgerEntry entry, Map<Long, LedgerLevel> levels) {
        if (access.isAdmin()) {
            return true;
        }
        List<Branch> branches = branchesOf(entry);
        if (branches.isEmpty()) {
            return false;
        }
        if (managesAll(entry, levels)) {
            return true;
        }
        if (entry.getType() == LedgerEntryType.OPENING_INSTALMENT) {
            return false;
        }
        LocalDate today = clock.today();
        return entry.getCreatedBy().equals(CurrentUser.usernameOrSystem())
                && entry.getCreatedAt().toLocalDate().equals(today)
                && entry.getEntryDate().equals(today)
                && branches.stream().allMatch(branch -> covers(levels, branch, LedgerLevel.RECORD));
    }

    private static boolean managesAll(LedgerEntry entry, Map<Long, LedgerLevel> levels) {
        return branchesOf(entry).stream().allMatch(branch -> covers(levels, branch, LedgerLevel.MANAGE));
    }

    private static boolean covers(Map<Long, LedgerLevel> levels, Branch branch, LedgerLevel required) {
        LedgerLevel level = levels.get(branch.getId());
        return level != null && level.covers(required);
    }

    record Lock(ErrorCode code, String message) {
    }

    /**
     * @param admin         isteyen kişi yönetici
     * @param levels        isteyen kişinin gördüğü mağazalar ve seviyesi
     * @param lockedThrough kasaların en son kapanış günü; hiç kapanmamış kasa yoktur
     * @param settledBranches banka ödemesinin kapattığı kayıtların mağazaları; yöneticide boş
     */
    record Facts(boolean admin, Map<Long, LedgerLevel> levels, Map<Long, LocalDate> lockedThrough,
                 Map<Long, Set<Long>> settledBranches) {
    }
}
