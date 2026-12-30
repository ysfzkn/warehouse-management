package com.warehouse.service.ledger;

import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.DayClosingRepository.LastClosing;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository.DailyNet;
import com.warehouse.repository.ledger.LedgerEntryRepository.RegisterBalance;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Kasadaki nakit: bakiye, gün kilidi ve eksiye düşme denetimi.
 *
 * <p>Bakiye saklanmaz; açılış nakdine iptal edilmemiş hareketlerin günlük netleri eklenir.
 * Bu yüzden kasaya dokunan her yazma önce {@link #lock} çağırmalıdır: kilit alınmadan yapılan
 * denetim, henüz bitmemiş başka bir işlemin çıkışını göremez. İşlem {@code READ COMMITTED}
 * olmalıdır ki kilidi bekledikten sonraki sorgular o işlemin yazdığını görsün.</p>
 *
 * <p>Kilitten önce okunmuş bir hareket eskimiştir. Onu değiştirecek işlem, kasa kilitlerini
 * aldıktan sonra hareketi {@code PESSIMISTIC_WRITE} ile yeniden okumalı ({@code refresh}) ve
 * bütün denetimleri o hâliyle yinelemelidir. Kilit sırası her yerde aynıdır: önce kasalar
 * (id sırasıyla), sonra hareketler (id sırasıyla).</p>
 */
@Service
@Transactional(readOnly = true)
public class CashBalanceService {

    private static final Set<LedgerEntryType> INFLOWS = EnumSet.of(
            LedgerEntryType.SALE, LedgerEntryType.INSTALMENT_COLLECTION, LedgerEntryType.CASH_IN,
            LedgerEntryType.COUNT_SURPLUS);
    /** Kasalar arası aktarım burada çıkış kasası içindir; giren kasa karşı kasa alanından bulunur. */
    private static final Set<LedgerEntryType> OUTFLOWS = EnumSet.of(
            LedgerEntryType.EXPENSE, LedgerEntryType.BANK_DEPOSIT, LedgerEntryType.CASH_OUT,
            LedgerEntryType.COUNT_SHORTAGE, LedgerEntryType.REGISTER_TRANSFER);
    private static final Set<LedgerEntryType> CASH_TYPES = Stream.concat(INFLOWS.stream(), OUTFLOWS.stream())
            .collect(Collectors.toUnmodifiableSet());
    private static final DateTimeFormatter DATE_TEXT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final CashRegisterRepository registerRepository;
    private final LedgerEntryRepository entryRepository;
    private final DayClosingRepository closingRepository;
    private final EntityManager entityManager;

    public CashBalanceService(CashRegisterRepository registerRepository, LedgerEntryRepository entryRepository,
                              DayClosingRepository closingRepository, EntityManager entityManager) {
        this.registerRepository = registerRepository;
        this.entryRepository = entryRepository;
        this.closingRepository = closingRepository;
        this.entityManager = entityManager;
    }

    /**
     * Kasa satırlarını işlem bitene kadar kilitler. Sıra hep id sırasıdır; karşılıklı aktarımlar
     * birbirini kilitleyemez. Boş değerler atlanır.
     *
     * <p>Satır yeniden okunur ({@code refresh}): kilit beklenirken değişen kasa eski hâliyle
     * kalmaz. Bu, entity üzerindeki yazılmamış değişiklikleri de siler; önce kilitleyin.</p>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Long... registerIds) {
        Arrays.stream(registerIds)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .forEach(id -> entityManager.refresh(register(id), LockModeType.PESSIMISTIC_WRITE));
    }

    /** Verilen günün sonunda kasada olması gereken nakit. */
    public BigDecimal balance(Long registerId, LocalDate date) {
        return balances(List.of(registerId), date).get(registerId);
    }

    /** {@link #balance}, birçok kasa için tek sorguda. */
    public Map<Long, BigDecimal> balances(Collection<Long> registerIds, LocalDate date) {
        if (registerIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> balances = entryRepository
                .findBalances(registerIds, date, CASH_TYPES, INFLOWS, LedgerPaymentMethod.CASH).stream()
                .collect(Collectors.toUnmodifiableMap(RegisterBalance::getRegisterId, RegisterBalance::getBalance));
        if (!balances.keySet().containsAll(registerIds)) {
            throw new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return balances;
    }

    /** Geri açılmamış en son kapanışın günü; o gün ve öncesi kilitlidir. */
    public Optional<LocalDate> lockedThrough(Long registerId) {
        return Optional.ofNullable(lockedThrough(List.of(registerId)).get(registerId));
    }

    /** {@link #lockedThrough(Long)}, birçok kasa için tek sorguda. Hiç kapanmamış kasa haritada yoktur. */
    public Map<Long, LocalDate> lockedThrough(Collection<Long> registerIds) {
        if (registerIds.isEmpty()) {
            return Map.of();
        }
        return closingRepository.findLockedThrough(registerIds).stream()
                .collect(Collectors.toUnmodifiableMap(LastClosing::getRegisterId, LastClosing::getClosingDate));
    }

    public boolean isLocked(Long registerId, LocalDate date) {
        return isLocked(lockedThrough(registerId).orElse(null), date);
    }

    /** @param lockedThrough kasanın en son kapanışının günü; hiç kapanmadıysa {@code null} */
    static boolean isLocked(LocalDate lockedThrough, LocalDate date) {
        return lockedThrough != null && !date.isAfter(lockedThrough);
    }

    public void assertUnlocked(Long registerId, LocalDate date) {
        if (isLocked(registerId, date)) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_DAY_LOCKED);
        }
    }

    /**
     * {@code from} ve sonrasındaki hiçbir gün sonunda kasa eksiye düşmemeli. Gün içindeki
     * sıraya bakılmaz.
     */
    public void assertNeverNegative(Long registerId, LocalDate from) {
        BigDecimal running = register(registerId).getOpeningCash();
        for (DailyNet day : dailyNets(registerId)) {
            running = running.add(day.getNet());
            if (running.signum() < 0 && !day.getEntryDate().isBefore(from)) {
                throw negative(registerId, day.getEntryDate());
            }
        }
    }

    private List<DailyNet> dailyNets(Long registerId) {
        return entryRepository.findDailyCashNets(registerId, CASH_TYPES, INFLOWS, LedgerPaymentMethod.CASH);
    }

    private CashRegister register(Long registerId) {
        return registerRepository.findById(registerId)
                .orElseThrow(() -> new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private WarehouseManagementException negative(Long registerId, LocalDate date) {
        String cashOut = entryRepository
                .findCashOuts(registerId, date, OUTFLOWS, LedgerPaymentMethod.CASH, PageRequest.of(0, 1))
                .stream()
                .findFirst()
                .map(CashBalanceService::describe)
                .map(text -> " O günün son nakit çıkışı: " + text + ".")
                .orElse("");
        return new WarehouseManagementException(ErrorCode.LEDGER_CASH_NEGATIVE,
                DATE_TEXT.format(date) + " günü sonunda kasadaki nakit eksiye düşüyor." + cashOut
                        + " Tutarı, tarihi ya da kasayı kontrol edip yeniden deneyin.");
    }

    private static String describe(LedgerEntry entry) {
        return entry.getDescription() != null ? entry.getDescription() : entry.getType().label();
    }
}
