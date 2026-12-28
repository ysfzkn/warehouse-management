package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingDto;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.util.CurrentUser;
import com.warehouse.util.TurkishText;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.required;
import static com.warehouse.service.ledger.LedgerChecks.validReason;

/**
 * Gün kapatır ve açar. Kapanış sayılan nakdi kaydeder, fark varsa kasa fazlası ya da açığı
 * hareketi yazar ve o gün ile öncesini kilitler.
 *
 * <p>İki işlem de kasayı kilitledikten sonra karar verir; bu yüzden {@code READ COMMITTED}
 * çalışır (bkz. {@link CashBalanceService}).</p>
 */
@Service
public class DayClosingService {

    private static final String SHORTAGE_DESCRIPTION = "Gün sonu sayımında kasa açığı";
    private static final String SURPLUS_DESCRIPTION = "Gün sonu sayımında kasa fazlası";
    private static final String EXPECTED_CHANGED =
            "Kasada olması gereken tutar siz sayarken değişti. Yenileyip tekrar deneyin.";

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final LedgerClock clock;
    private final DayClosingRepository closingRepository;
    private final CashRegisterRepository registerRepository;
    private final LedgerEntryRepository entryRepository;
    private final LedgerHistoryService history;
    private final EntityManager entityManager;

    public DayClosingService(LedgerAccess access, CashBalanceService cashBalance, LedgerClock clock,
                             DayClosingRepository closingRepository, CashRegisterRepository registerRepository,
                             LedgerEntryRepository entryRepository, LedgerHistoryService history,
                             EntityManager entityManager) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.clock = clock;
        this.closingRepository = closingRepository;
        this.registerRepository = registerRepository;
        this.entryRepository = entryRepository;
        this.history = history;
        this.entityManager = entityManager;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DayClosingDto close(DayClosingRequest request) {
        CashRegister register = found(registerRepository.findById(required(request.registerId(), "Kasa")));
        requireManage(register);
        LocalDate date = required(request.date(), "Tarih");
        if (date.isAfter(clock.today())) {
            throw invalid("İleri tarihli gün kapatılamaz. Bugünü ya da geçmiş bir günü seçin.");
        }
        BigDecimal counted = validCounted(request.counted());
        BigDecimal seen = required(request.expected(), "Beklenen tutar");

        cashBalance.lock(register.getId());
        requireManage(register);
        requireActive(register);
        if (date.isBefore(register.getOpeningDate())) {
            throw invalid("Kasanın açılış tarihinden önceki gün kapatılamaz. Daha yeni bir tarih seçin.");
        }
        cashBalance.assertUnlocked(register.getId(), date);
        BigDecimal expected = cashBalance.balance(register.getId(), date).setScale(LedgerAmounts.DECIMALS);
        if (expected.compareTo(seen) != 0) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_STALE, EXPECTED_CHANGED);
        }

        DayClosing closing = new DayClosing();
        closing.setRegister(register);
        closing.setClosingDate(date);
        closing.setExpected(expected);
        closing.setCounted(counted);
        closing.setClosedBy(CurrentUser.usernameOrSystem());
        closing.setClosedAt(clock.now());
        closingRepository.saveAndFlush(closing);
        recordDifference(closing);
        cashBalance.assertNeverNegative(register.getId(), date);
        return toDto(closing);
    }

    /**
     * Kasanın en son kapanışını geri açar: fark hareketi iptal edilir, gün yeniden düzenlenebilir.
     * Pasif kasada da yapılabilir.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DayClosingDto reopen(Long id, CancelRequest request) {
        String reason = validReason(request.reason());
        DayClosing closing = found(closingRepository.findById(id));
        CashRegister register = closing.getRegister();
        requireManage(register);

        cashBalance.lock(register.getId());
        requireManage(register);
        // Kilit beklenirken başkası açmış olabilir.
        entityManager.refresh(closing);
        if (closing.getReopenedAt() != null) {
            throw invalid("Bu gün zaten açılmış. Sayfayı yenileyin.");
        }
        if (!isLatest(closing)) {
            throw invalid("Yalnızca en son kapanış açılabilir. Önce daha yeni günü açın.");
        }
        ClosingSnapshot before = ClosingSnapshot.of(closing);
        closing.setReopenedBy(CurrentUser.usernameOrSystem());
        closing.setReopenedAt(clock.now());
        closing.setReopenReason(reason);
        closingRepository.saveAndFlush(closing);
        entryRepository.findByClosingIdAndCancelledAtIsNull(id)
                .ifPresent(difference -> cancelDifference(difference, reason));
        cashBalance.assertNeverNegative(register.getId(), closing.getClosingDate());
        history.record(LedgerHistoryService.CLOSING, id, LedgerHistoryService.REOPEN, reason, before, null);
        return toDto(closing);
    }

    /**
     * Kişi bu günü şimdi kapatabilir mi; {@link #close} aynı koşulları ayrı ayrı sebep söyleyerek
     * denetler. Kasanın kilidi ve kişinin mağazadaki seviyesi listeler için toplu okunup verilir.
     */
    boolean isClosable(CashRegister register, LocalDate date, LocalDate lockedThrough, LedgerLevel level) {
        return level == LedgerLevel.MANAGE && isActive(register)
                && !date.isAfter(clock.today()) && !date.isBefore(register.getOpeningDate())
                && !CashBalanceService.isLocked(lockedThrough, date);
    }

    /**
     * Görünürlüğü çağıran denetler. Lazy alanlar okunduğu için bir işlemin içinden çağrılır.
     *
     * @param lockedThrough kasanın geri açılmamış en son kapanışının günü, yoksa {@code null}
     * @param level         isteyen kişinin kasanın mağazasındaki seviyesi, yoksa {@code null}
     */
    static DayClosingDto toDto(DayClosing closing, LocalDate lockedThrough, LedgerLevel level) {
        boolean reopenable = closing.getReopenedAt() == null && closing.getClosingDate().equals(lockedThrough)
                && level == LedgerLevel.MANAGE;
        BigDecimal expected = closing.getExpected().setScale(LedgerAmounts.DECIMALS);
        BigDecimal counted = closing.getCounted().setScale(LedgerAmounts.DECIMALS);
        return new DayClosingDto(closing.getId(), closing.getRegister().getId(), closing.getClosingDate(), expected,
                counted, counted.subtract(expected), closing.getClosedBy(), closing.getClosedAt(), reopenable);
    }

    /** {@link #toDto(DayClosing, LocalDate, LedgerLevel)}, kilidi ve seviyeyi kendisi okuyarak. */
    @Transactional(readOnly = true)
    public DayClosingDto toDto(DayClosing closing) {
        CashRegister register = closing.getRegister();
        return toDto(closing, cashBalance.lockedThrough(register.getId()).orElse(null),
                access.levelFor(register.getBranch().getId()).orElse(null));
    }

    /** Kilitten önce ve sonra sorulur: yetki, kilit beklenirken düşürülmüş olabilir. */
    private void requireManage(CashRegister register) {
        access.require(register.getBranch().getId(), LedgerLevel.MANAGE);
    }

    /** Geçerli kapanışlar kasada günde tektir; günü kilit sınırı olan, en sonuncusudur. */
    private boolean isLatest(DayClosing closing) {
        return cashBalance.lockedThrough(closing.getRegister().getId())
                .filter(closing.getClosingDate()::equals)
                .isPresent();
    }

    /** Sayılan ile beklenen aynıysa hareket yazılmaz. */
    private void recordDifference(DayClosing closing) {
        BigDecimal difference = closing.getCounted().subtract(closing.getExpected());
        if (difference.signum() == 0) {
            return;
        }
        boolean shortage = difference.signum() < 0;
        LedgerEntry entry = new LedgerEntry();
        entry.setType(shortage ? LedgerEntryType.COUNT_SHORTAGE : LedgerEntryType.COUNT_SURPLUS);
        entry.setEntryDate(closing.getClosingDate());
        entry.setAmount(difference.abs());
        entry.setRegister(closing.getRegister());
        entry.setClosing(closing);
        entry.setDescription(shortage ? SHORTAGE_DESCRIPTION : SURPLUS_DESCRIPTION);
        entry.setCreatedBy(closing.getClosedBy());
        entry.setCreatedAt(closing.getClosedAt());
        entry.setSearchText(TurkishText.normalizeForSearch(entry.getDescription(), entry.getCreatedBy()));
        entryRepository.saveAndFlush(entry);
    }

    /** Fark hareketinin geçmişi, elle iptal edilen kayıtla aynı biçimde yazılır. */
    private void cancelDifference(LedgerEntry difference, String reason) {
        LedgerEntrySnapshot before = LedgerEntrySnapshot.of(difference);
        difference.setCancelledAt(clock.now());
        difference.setCancelledBy(CurrentUser.usernameOrSystem());
        difference.setCancelReason(reason);
        entryRepository.saveAndFlush(difference);
        history.record(LedgerHistoryService.ENTRY, difference.getId(), LedgerHistoryService.CANCEL, reason,
                before, null);
    }

    /** Kapatırken çıkan fazla, pasif kasada hiçbir hareketle çıkarılamazdı. */
    private static void requireActive(CashRegister register) {
        if (!isActive(register)) {
            throw invalid("Pasif kasanın ya da mağazanın günü kapatılamaz. Önce yeniden etkinleştirin.");
        }
    }

    private static boolean isActive(CashRegister register) {
        return register.isActive() && register.getBranch().isActive();
    }

    private static BigDecimal validCounted(BigDecimal counted) {
        required(counted, "Sayılan tutar");
        if (counted.signum() < 0 || !LedgerAmounts.isStorable(counted)) {
            throw invalid("Sayılan tutar eksi olamaz ve en fazla iki ondalıklı olabilir. Tutarı düzeltin.");
        }
        return counted.setScale(LedgerAmounts.DECIMALS);
    }

    /** Geri açılırken geçmişe yazılan hâl. Tarih metin olarak tutulur. */
    private record ClosingSnapshot(Long registerId, String registerName, String date, BigDecimal expected,
                                   BigDecimal counted) {

        static ClosingSnapshot of(DayClosing closing) {
            return new ClosingSnapshot(closing.getRegister().getId(), closing.getRegister().getName(),
                    closing.getClosingDate().toString(),
                    closing.getExpected().setScale(LedgerAmounts.DECIMALS),
                    closing.getCounted().setScale(LedgerAmounts.DECIMALS));
        }
    }
}
