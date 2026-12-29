package com.warehouse.service.ledger;

import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.util.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.EnumSet;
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

    private static final String CANCELLED = "Bu kayıt iptal edilmiş.";
    private static final String SETTLED = "Bu satışın parası bankadan yatmış. Önce banka ödemesini geri alın.";
    private static final String DAY_CLOSED = "Bu kasanın günü kapalı. Önce günü yeniden açın.";
    private static final String SYSTEM_ENTRY = "Bu kayıt buradan değiştirilemez.";
    private static final String NOT_ALLOWED = "Bu kaydı düzeltme yetkiniz yok.";
    /** Banka ödemesi ve kasa farkı kendi ekranlarından yazılır ve geri alınır. */
    private static final Set<LedgerEntryType> SYSTEM_TYPES = EnumSet.of(
            LedgerEntryType.BANK_SETTLEMENT, LedgerEntryType.COUNT_SURPLUS, LedgerEntryType.COUNT_SHORTAGE);

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final LedgerClock clock;

    public LedgerEntryLocks(LedgerAccess access, CashBalanceService cashBalance, LedgerClock clock) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.clock = clock;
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
        return new Facts(access.levels(), cashBalance.lockedThrough(registerIds));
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
            return Optional.of(new Lock(ErrorCode.LEDGER_ALREADY_SETTLED, SETTLED));
        }
        if (registersOf(entry).stream()
                .anyMatch(register -> CashBalanceService.isLocked(
                        facts.lockedThrough().get(register.getId()), entry.getEntryDate()))) {
            return Optional.of(new Lock(ErrorCode.LEDGER_DAY_LOCKED, DAY_CLOSED));
        }
        if (SYSTEM_TYPES.contains(entry.getType())) {
            return Optional.of(new Lock(ErrorCode.INVALID_VALUE, SYSTEM_ENTRY));
        }
        return mayChange(entry, facts.levels()) ? Optional.empty()
                : Optional.of(new Lock(ErrorCode.UNAUTHORIZED_ACTION, NOT_ALLOWED));
    }

    /** Kaydın dokunduğu kasalar: hiç, bir ya da aktarımda iki. */
    static List<CashRegister> registersOf(LedgerEntry entry) {
        return Stream.of(entry.getRegister(), entry.getCounterRegister()).filter(Objects::nonNull).toList();
    }

    /**
     * Yönetme yetkisi olmayan kişi yalnızca bugün kendi girdiği, bugünün tarihini taşıyan kaydı
     * değiştirir. Aktarımda iki mağazaya da bakılır.
     */
    private boolean mayChange(LedgerEntry entry, Map<Long, LedgerLevel> levels) {
        if (access.isAdmin()) {
            return true;
        }
        if (entry.getType() == LedgerEntryType.OPENING_RECEIVABLE) {
            return false;
        }
        List<CashRegister> registers = registersOf(entry);
        if (registers.stream().allMatch(register -> covers(levels, register, LedgerLevel.MANAGE))) {
            return true;
        }
        LocalDate today = clock.today();
        return entry.getCreatedBy().equals(CurrentUser.usernameOrSystem())
                && entry.getCreatedAt().toLocalDate().equals(today)
                && entry.getEntryDate().equals(today)
                && registers.stream().allMatch(register -> covers(levels, register, LedgerLevel.RECORD));
    }

    private static boolean covers(Map<Long, LedgerLevel> levels, CashRegister register, LedgerLevel required) {
        LedgerLevel level = levels.get(register.getBranch().getId());
        return level != null && level.covers(required);
    }

    record Lock(ErrorCode code, String message) {
    }

    /**
     * @param levels        isteyen kişinin gördüğü mağazalar ve seviyesi
     * @param lockedThrough kasaların en son kapanış günü; hiç kapanmamış kasa yoktur
     */
    record Facts(Map<Long, LedgerLevel> levels, Map<Long, LocalDate> lockedThrough) {
    }
}
