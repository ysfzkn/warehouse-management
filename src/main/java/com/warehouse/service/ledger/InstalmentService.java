package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.InstalmentRequest;
import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.dto.ledger.LedgerEntryRequest.DownPayment;
import com.warehouse.dto.ledger.PlanDetailDto;
import com.warehouse.dto.ledger.PlanDetailDto.InstalmentDto;
import com.warehouse.dto.ledger.PlanDetailDto.State;
import com.warehouse.dto.ledger.RescheduleRequest;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.entity.ledger.LedgerInstalment;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerInstalmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.invalid;

/**
 * Taksit planının yazma kuralları. Kalan para saklanmadığı için tahsilat, düzeltme, iptal ve vade
 * değişimi önce plan satırını kilitler; aynı plana aynı anda gelen iki tahsilat kalanı aşamaz.
 *
 * <p>{@link LedgerEntryService} kasaları ve satırları kilitledikten sonra buradaki denetimleri
 * çağırır; vade değişimi para taşımadığı için yalnızca planı kilitler.</p>
 */
@Service
public class InstalmentService {

    private static final String DOWN_PAYMENT_DESCRIPTION = "Peşinat";
    private static final String PLAN_CHANGED = "Bu plan siz açtıktan sonra değişti. Yenileyip tekrar deneyin.";

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;
    private final LedgerInstalmentRepository instalmentRepository;
    private final LedgerEntryDrafts drafts;
    private final InstalmentQueryService queryService;
    private final LedgerHistoryService history;
    private final EntityManager entityManager;

    public InstalmentService(LedgerAccess access, LedgerClock clock, LedgerEntryRepository entryRepository,
                             LedgerInstalmentRepository instalmentRepository, LedgerEntryDrafts drafts,
                             InstalmentQueryService queryService, LedgerHistoryService history,
                             EntityManager entityManager) {
        this.access = access;
        this.clock = clock;
        this.entryRepository = entryRepository;
        this.instalmentRepository = instalmentRepository;
        this.drafts = drafts;
        this.queryService = queryService;
        this.history = history;
        this.entityManager = entityManager;
    }

    /** Görünmeyen, olmayan ve plan olmayan kayıt aynı cevabı verir. */
    LedgerEntry visiblePlan(Long id) {
        return found(Optional.of(access.visibleEntry(id)).filter(LedgerEntry::isInstalmentPlan));
    }

    /** Kilidi beklerken plan görünmeyen bir mağazaya taşınmış olabilir; görünürlük yeniden sorulur. */
    LedgerEntry lockVisiblePlan(Long id) {
        LedgerEntry plan = visiblePlan(id);
        entityManager.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
        return visiblePlan(id);
    }

    /** Henüz kaydedilmemiş planın denetlenmiş taksitleri ve peşinatı. */
    NewPlan newPlan(LedgerEntry plan, LedgerEntryRequest request) {
        LedgerEntry downPayment = downPaymentOf(plan, request);
        BigDecimal rest = plan.getAmount();
        LocalDate earliest = plan.getType() == LedgerEntryType.SALE ? plan.getEntryDate() : null;
        List<LedgerInstalment> rows = new ArrayList<>();
        if (downPayment != null) {
            rest = rest.subtract(downPayment.getAmount());
            if (rest.signum() <= 0) {
                throw invalid("Peşinat satış tutarından küçük olmalıdır. Tamamı alındıysa başka bir ödeme "
                        + "şekli seçin.");
            }
            rows.add(new LedgerInstalment(null, LedgerInstalment.DOWN_PAYMENT_SEQ, plan.getEntryDate(),
                    downPayment.getAmount()));
            earliest = plan.getEntryDate().plusDays(1);
        }
        for (InstalmentRequest row : InstalmentSchedule.validated(request.instalments(), rest, earliest)) {
            rows.add(new LedgerInstalment(null, rows.size() + (downPayment == null ? 1 : 0), row.dueDate(),
                    row.amount()));
        }
        return new NewPlan(rows, downPayment);
    }

    /** Kaydedilmiş planın taksitlerini ve peşinatını yazar. */
    void save(LedgerEntry plan, NewPlan details) {
        details.rows().forEach(row -> row.setPlanId(plan.getId()));
        instalmentRepository.saveAllAndFlush(details.rows());
        if (details.downPayment() != null) {
            LedgerEntry downPayment = entryRepository.saveAndFlush(details.downPayment());
            history.record(LedgerHistoryService.ENTRY, downPayment.getId(), LedgerHistoryService.CREATE, null, null,
                    LedgerEntrySnapshot.of(downPayment));
        }
    }

    /** Peşinat, satışın kasasına ve gününe yazılan bir tahsilattır; tahsilatla aynı denetimden geçer. */
    private LedgerEntry downPaymentOf(LedgerEntry sale, LedgerEntryRequest request) {
        DownPayment requested = request.downPayment();
        if (requested == null) {
            return null;
        }
        LedgerEntryRequest collection = new LedgerEntryRequest(null, LedgerEntryType.INSTALMENT_COLLECTION,
                sale.getEntryDate(), requested.amount(), requested.method(), sale.getRegister().getId(), null,
                requested.bankId(), null, DOWN_PAYMENT_DESCRIPTION, null, null, null, null,
                requested.expectedCommission(), null, null, null, null);
        LedgerEntryDrafts.requireFieldsOf(LedgerEntryType.INSTALMENT_COLLECTION, collection, true);
        LedgerEntry downPayment = drafts.draft(LedgerEntryType.INSTALMENT_COLLECTION, collection,
                drafts.registerOf(LedgerEntryType.INSTALMENT_COLLECTION, collection), null,
                drafts.branchOf(LedgerEntryType.INSTALMENT_COLLECTION, collection), null);
        downPayment.setPlan(sale);
        downPayment.setCreatedBy(sale.getCreatedBy());
        downPayment.setCreatedAt(sale.getCreatedAt());
        downPayment.setSearchText(LedgerEntryDrafts.searchText(downPayment));
        return downPayment;
    }

    /** @param selfId düzeltilen tahsilat; girişte {@code null}. Plan kilitlenmiş olmalıdır. */
    void requireCollectable(LedgerEntry plan, LedgerEntry collection, Long selfId) {
        if (plan.getCancelledAt() != null) {
            throw invalid("Bu taksitli satış silinmiş, tahsilat girilemez. Sayfayı yenileyin.");
        }
        if (collection.getEntryDate().isBefore(plan.getEntryDate())) {
            throw invalid("Tahsilat tarihi planın tarihinden önce olamaz. Daha yeni bir tarih seçin.");
        }
        BigDecimal remaining = plan.getAmount().subtract(sum(collectionsOf(plan).stream()
                .filter(other -> !other.getId().equals(selfId)).toList()));
        if (remaining.signum() == 0) {
            throw invalid("Bu planın tamamı tahsil edilmiş. Sayfayı yenileyin.");
        }
        if (collection.getAmount().compareTo(remaining) > 0) {
            throw invalid("Planda tahsil edilecek " + LedgerAmounts.text(remaining)
                    + " kaldı. Tutarı en fazla bu kadar yazın.");
        }
    }

    /** Düzeltmede ödeme şekli taksitliye çevrilemez, taksitliden de çıkarılamaz. */
    static void requireSamePlanKind(LedgerEntry entry, LedgerPaymentMethod requested) {
        if (entry.getType() == LedgerEntryType.SALE && requested != entry.getMethod()
                && (entry.isInstalmentPlan() || requested == LedgerPaymentMethod.INSTALMENT)) {
            throw invalid("Taksitli satışın ödeme şekli değiştirilemez, başka satış da taksitliye çevrilemez. "
                    + "Kaydı silip yeniden girin.");
        }
    }

    /**
     * Düzeltilen planın ya da tahsilatın yeni hâli plana uyuyor mu; ikisi de değilse soru yoktur.
     * Kayıt ve planı kilitlenmiş olmalıdır.
     */
    void requireConsistent(LedgerEntry entry, LedgerEntry draft) {
        if (entry.getPlan() != null) {
            requireCollectable(entry.getPlan(), draft, entry.getId());
        }
        if (!entry.isInstalmentPlan()) {
            return;
        }
        if (draft.getAmount().compareTo(entry.getAmount()) != 0) {
            throw invalid("Taksitli kaydın tutarı değiştirilemez. Kaydı silip yeniden girin.");
        }
        LocalDate date = draft.getEntryDate();
        if (collectionsOf(entry).stream().anyMatch(collection -> date.isAfter(collection.getEntryDate()))) {
            throw invalid("Planın tarihi ilk tahsilattan sonra olamaz. Daha eski bir tarih seçin.");
        }
        if (entry.getType() == LedgerEntryType.SALE) {
            requireBeforeFirstDue(entry, date);
        }
    }

    private void requireBeforeFirstDue(LedgerEntry sale, LocalDate date) {
        List<LedgerInstalment> rows = instalmentRepository.findByPlanIdOrderBySeq(sale.getId());
        boolean hasDownPayment = rows.get(0).isDownPayment();
        LocalDate firstDue = rows.get(hasDownPayment ? 1 : 0).getDueDate();
        if (date.isAfter(firstDue) || hasDownPayment && date.equals(firstDue)) {
            throw invalid("Satış tarihi ilk vadeden sonra, peşinat varsa ilk vadeyle aynı gün olamaz. "
                    + "Daha eski bir tarih seçin.");
        }
    }

    /** Peşinat satırının vadesi satış günüdür; satışın tarihi düzeltilince o da taşınır. */
    void followDate(LedgerEntry plan) {
        if (plan.isInstalmentPlan()) {
            instalmentRepository.findByPlanIdOrderBySeq(plan.getId()).stream()
                    .filter(LedgerInstalment::isDownPayment)
                    .forEach(row -> row.setDueDate(plan.getEntryDate()));
        }
    }

    /** Planın iptal edilmemiş tahsilatları; plan olmayan kayıtta boş. */
    List<LedgerEntry> collectionsOf(LedgerEntry entry) {
        return entry.isInstalmentPlan()
                ? entryRepository.findByPlanIdAndCancelledAtIsNullOrderByEntryDateAscIdAsc(entry.getId())
                : List.of();
    }

    /**
     * Planla birlikte iptal edilecek peşinat. Başka tahsilat varsa plan iptal edilemez: müşterinin
     * parası hangi satışa ait olduğu bilinmeden kalırdı.
     */
    Optional<LedgerEntry> downPaymentToCancel(LedgerEntry entry) {
        List<LedgerEntry> collections = collectionsOf(entry);
        if (collections.isEmpty()) {
            return Optional.empty();
        }
        LedgerEntry only = collections.get(0);
        if (collections.size() > 1 || !only.getCreatedAt().equals(entry.getCreatedAt())
                || !only.getCreatedBy().equals(entry.getCreatedBy())) {
            throw invalid("Bu planın tahsilatı var. Önce tahsilatları silin.");
        }
        return Optional.of(only);
    }

    /**
     * Ödenmemiş kısmın vadelerini ve tutarlarını değiştirir. Gün kapalıyken de yapılır, para değişmez.
     *
     * <p>Peşinat tahsilatı sonradan azaltılmış ya da iptal edilmişse peşinat satırı alınan paraya
     * iner, eksik kalan taksitlere dağıtılır; yoksa satış gününden beri gecikmiş görünürdü.</p>
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlanDetailDto reschedule(Long id, RescheduleRequest request) {
        requireManage(visiblePlan(id));
        LedgerEntry plan = lockVisiblePlan(id);
        requireManage(plan);
        if (plan.getCancelledAt() != null) {
            throw invalid("Bu taksitli satış silinmiş. Sayfayı yenileyin.");
        }
        if (!plan.getVersion().equals(request.version())) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_STALE, PLAN_CHANGED);
        }
        List<LedgerInstalment> all = instalmentRepository.findByPlanIdOrderBySeq(id);
        List<LedgerInstalment> current = all.stream().filter(row -> !row.isDownPayment()).toList();
        BigDecimal collected = sum(collectionsOf(plan));
        BigDecimal downPayment = all.stream().filter(LedgerInstalment::isDownPayment).findFirst()
                .map(row -> row.getAmount().min(collected)).orElse(BigDecimal.ZERO);
        LocalDate earliest = plan.getType() == LedgerEntryType.OPENING_INSTALMENT ? null
                : downPayment.signum() == 0 ? plan.getEntryDate() : plan.getEntryDate().plusDays(1);
        List<InstalmentRequest> requested = InstalmentSchedule.validated(request.instalments(),
                plan.getAmount().subtract(downPayment), earliest);
        requirePaidKept(InstalmentSchedule.allocate(all, collected, clock.today()).stream()
                .filter(row -> row.seq() != LedgerInstalment.DOWN_PAYMENT_SEQ).toList(), requested);

        ScheduleSnapshot before = ScheduleSnapshot.of(all);
        lowerDownPayment(all, downPayment);
        replace(id, current, requested);
        ScheduleSnapshot now = ScheduleSnapshot.of(instalmentRepository.findByPlanIdOrderBySeq(id));
        if (!before.equals(now)) {
            // İşaret planın eski hâli içindi.
            plan.setCheckedAt(null);
            plan.setCheckedBy(null);
            entityManager.lock(plan, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
            history.record(LedgerHistoryService.ENTRY, id, LedgerHistoryService.UPDATE, null, before, now);
        }
        return queryService.detail(id);
    }

    private void requireManage(LedgerEntry plan) {
        access.require(plan.ownerBranch().getId(), LedgerLevel.MANAGE);
    }

    private static void requirePaidKept(List<InstalmentDto> current, List<InstalmentRequest> requested) {
        for (int i = 0; i < current.size(); i++) {
            InstalmentDto old = current.get(i);
            InstalmentRequest row = i < requested.size() ? requested.get(i) : null;
            if (old.state() == State.PAID && (row == null || !row.dueDate().equals(old.dueDate())
                    || row.amount().compareTo(old.amount()) != 0)) {
                throw invalid((i + 1) + ". taksit ödenmiş; vadesi ve tutarı değiştirilemez. Olduğu gibi bırakın.");
            }
            if (old.paid().signum() > 0 && (row == null || row.amount().compareTo(old.paid()) < 0)) {
                throw invalid((i + 1) + ". taksitin " + LedgerAmounts.text(old.paid())
                        + " kadarı ödenmiş. Tutarı bundan küçük yazmayın.");
            }
        }
    }

    private void lowerDownPayment(List<LedgerInstalment> rows, BigDecimal amount) {
        rows.stream().filter(LedgerInstalment::isDownPayment).forEach(row -> {
            if (amount.signum() == 0) {
                instalmentRepository.delete(row);
            } else {
                row.setAmount(amount);
            }
        });
    }

    /** Var olan satırlar yerinde değişir: silip yeniden eklemek tekil (plan, sıra) kısıtına takılırdı. */
    private void replace(Long planId, List<LedgerInstalment> current, List<InstalmentRequest> requested) {
        List<LedgerInstalment> after = new ArrayList<>();
        for (int i = 0; i < requested.size(); i++) {
            InstalmentRequest row = requested.get(i);
            if (i < current.size()) {
                current.get(i).setDueDate(row.dueDate());
                current.get(i).setAmount(row.amount());
                after.add(current.get(i));
            } else {
                after.add(new LedgerInstalment(planId, i + 1, row.dueDate(), row.amount()));
            }
        }
        if (current.size() > requested.size()) {
            instalmentRepository.deleteAll(current.subList(requested.size(), current.size()));
        }
        instalmentRepository.saveAllAndFlush(after);
    }

    private static BigDecimal sum(List<LedgerEntry> entries) {
        return entries.stream().map(LedgerEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * @param rows        taksitler, peşinat varsa en başta; plan kimlikleri kaydedilirken yazılır
     * @param downPayment satışla birlikte alınan para; yoksa {@code null}
     */
    record NewPlan(List<LedgerInstalment> rows, LedgerEntry downPayment) {
    }

    /**
     * Geçmişe yazılan plan. Tarih metin olarak tutulur.
     *
     * @param downPayment peşinat satırının tutarı; yoksa {@code null}
     */
    private record ScheduleSnapshot(BigDecimal downPayment, List<Line> instalments) {

        static ScheduleSnapshot of(List<LedgerInstalment> rows) {
            return new ScheduleSnapshot(rows.stream().filter(LedgerInstalment::isDownPayment).findFirst()
                    .map(row -> LedgerAmounts.scaled(row.getAmount())).orElse(null),
                    rows.stream().filter(row -> !row.isDownPayment())
                    .map(row -> new Line(row.getDueDate().toString(), LedgerAmounts.scaled(row.getAmount())))
                    .toList());
        }

        private record Line(String dueDate, BigDecimal amount) {
        }
    }
}
