package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.InstalmentService.NewPlan;
import com.warehouse.util.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.requestIdTaken;
import static com.warehouse.service.ledger.LedgerChecks.required;
import static com.warehouse.service.ledger.LedgerChecks.validReason;
import static com.warehouse.service.ledger.LedgerEntryLocks.registersOf;

/**
 * Deftere hareket ekler, düzeltir ve iptal eder; hiçbir satır silinmez. Alan kuralları
 * {@link LedgerEntryDrafts}, taksit kuralları {@link InstalmentService} içindedir.
 *
 * <p>Sıra önemlidir: yetki, kasa kilidi, istek kimliği, gün kilidi, kayıt, eksiye düşme
 * denetimi. İşlem {@code @Transactional} yerine elle açılır: tekil kısıta takılan işlem yalnızca
 * geri alınabilir, ilk kayıt ancak yeni bir işlemde okunur.</p>
 *
 * <p>Düzeltme ve iptalde sıra: görünürlük, eski ve yeni kasaların kilidi, kaydın kilitlenip
 * yeniden okunması (tahsilatta planı da), sonra bütün denetimler. Kilitten önce okunan kayda
 * güvenilmez.</p>
 */
@Service
public class LedgerEntryService {

    private static final String STALE = "Bu kayıt siz açtıktan sonra değişti. Yenileyip tekrar deneyin.";

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final DayClosingService closings;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;
    private final LedgerEntryDrafts drafts;
    private final InstalmentService instalments;
    private final LedgerHistoryService history;
    private final LedgerEntryLocks locks;
    private final LedgerEntryMapper mapper;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    public LedgerEntryService(LedgerAccess access, CashBalanceService cashBalance, DayClosingService closings,
                              LedgerClock clock, LedgerEntryRepository entryRepository,
                              LedgerEntryDrafts drafts, InstalmentService instalments,
                              LedgerHistoryService history, LedgerEntryLocks locks, LedgerEntryMapper mapper,
                              EntityManager entityManager,
                              PlatformTransactionManager transactionManager) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.closings = closings;
        this.clock = clock;
        this.entryRepository = entryRepository;
        this.drafts = drafts;
        this.instalments = instalments;
        this.history = history;
        this.locks = locks;
        this.mapper = mapper;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Aynı kişinin aynı {@code requestId} ile gönderdiği istek, içeriği farklı olsa da ilk
     * açılan kaydı döndürür. Başka bir işlemin içinden çağrılmamalıdır: çağıranın işlemine
     * katılır ve çift gönderimde ilk kaydı okuyamaz. Bu zorlanmaz, çünkü testler her çağrıyı
     * geri alınan bir işlemin içinde yapar.
     */
    public LedgerEntryDto create(LedgerEntryRequest request) {
        UUID requestId = required(request.requestId(), "İstek kimliği");
        try {
            return transaction.execute(status -> replay(requestId).orElseGet(() -> insert(request)));
        } catch (DataIntegrityViolationException violation) {
            // Aynı istek aynı anda iki kez geldiyse kaybeden, kazananın kaydını döndürür.
            return transaction.execute(status -> replay(requestId)).orElseThrow(() -> violation);
        }
    }

    /**
     * Kaydın türü ve giren kişisi dışındaki her şeyi isteğe göre değiştirir; kurallar girişle
     * aynıdır. Kayıtta zaten duran banka, gider türü, kasa ve mağaza sonradan pasife alınmış olsa
     * da korunabilir. Hiçbir şey değişmiyorsa geçmişe yazılmaz.
     *
     * <p>Mağazayı yöneten kişi kapalı günü de düzeltir; sayılan nakit değişmez, gün sonu farkı
     * yeniden hesaplanır.</p>
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LedgerEntryDto update(Long id, LedgerEntryRequest request) {
        boolean cashless = request.type() != null && !LedgerEntry.usesRegister(request.type(), request.method());
        LedgerEntry entry = lockForChange(id, request.version(), false,
                cashless ? null : request.registerId(), request.counterRegisterId());
        if (required(request.type(), "Tür") != entry.getType()) {
            throw invalid("Kaydın türü değiştirilemez. Kaydı silip yenisini girin.");
        }
        InstalmentService.requireSamePlanKind(entry, request.method());
        if (entry.getPlan() == null && request.planId() != null) {
            throw invalid("Kayıt sonradan taksit planına bağlanamaz. Kaydı silip taksit ödemesi olarak girin.");
        }
        LedgerEntryDrafts.requireFieldsOf(entry.getType(), request, entry.getPlan() != null);
        LedgerEntryDrafts.requireNoPlanFields(request);
        CashRegister register = drafts.registerOf(entry.getType(), request);
        Branch branch = drafts.branchOf(entry.getType(), request);
        CashRegister counter = request.counterRegisterId() == null ? null
                : drafts.writableRegister(entry.getType(), request.counterRegisterId());
        LedgerEntry draft = drafts.draft(entry.getType(), request, register, counter, branch, entry);
        instalments.requireConsistent(entry, draft);
        registersOf(draft).forEach(target -> requireOpenOrManaged(target, draft.getEntryDate()));

        LedgerEntrySnapshot before = LedgerEntrySnapshot.of(entry);
        List<CashRegister> touched = Stream.concat(registersOf(entry).stream(), registersOf(draft).stream())
                .toList();
        LocalDate previousDate = entry.getEntryDate();
        copy(draft, entry);
        LedgerEntrySnapshot after = LedgerEntrySnapshot.of(entry);
        if (!before.equals(after)) {
            entry.setSearchText(LedgerEntryDrafts.searchText(entry));
            entry.setUpdatedAt(clock.now());
            // İşaret kaydın eski hâli içindi.
            entry.setCheckedAt(null);
            entry.setCheckedBy(null);
            instalments.followDate(entry);
            entryRepository.saveAndFlush(entry);
            history.record(LedgerHistoryService.ENTRY, id, LedgerHistoryService.UPDATE, null, before, after);
            settleCash(touched, previousDate, entry.getEntryDate());
        }
        return mapper.toDto(entry);
    }

    /**
     * Kayıt silinmez; toplamlardan ve kasadan çıkar, sebebiyle birlikte durur. Taksitli satışla
     * birlikte yazılan peşinat da onunla iptal edilir.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LedgerEntryDto cancel(Long id, CancelRequest request) {
        String reason = validReason(request.reason());
        LedgerEntry entry = lockForChange(id, request.version(), true);
        Optional<LedgerEntry> downPayment = instalments.downPaymentToCancel(entry);
        downPayment.ifPresent(collection -> {
            requireUnlocked(collection, "Satışın peşinatı silinemiyor. ");
            cancel(collection, reason);
        });
        cancel(entry, reason);
        return mapper.toDto(entry);
    }

    private void cancel(LedgerEntry entry, String reason) {
        LedgerEntrySnapshot before = LedgerEntrySnapshot.of(entry);
        entry.setCancelledAt(clock.now());
        entry.setCancelledBy(CurrentUser.usernameOrSystem());
        entry.setCancelReason(reason);
        entryRepository.saveAndFlush(entry);
        history.record(LedgerHistoryService.ENTRY, entry.getId(), LedgerHistoryService.CANCEL, reason, before, null);
        settleCash(registersOf(entry), entry.getEntryDate(), entry.getEntryDate());
    }

    /** İlk girişten sonraki değişiklikler, eskiden yeniye. Görünmeyen mağazanın kasa adı geçmişte de verilmez. */
    @Transactional(readOnly = true)
    public List<LedgerHistoryDto> history(Long id) {
        access.visibleEntry(id);
        Set<Long> visible = access.levels().keySet();
        List<LedgerHistoryDto> changes = history.list(LedgerHistoryService.ENTRY, id).stream()
                .filter(change -> !LedgerHistoryService.CREATE.equals(change.action())).toList();
        changes.forEach(change -> {
            LedgerEntrySnapshot.hideNames(change.before(), visible);
            LedgerEntrySnapshot.hideNames(change.after(), visible);
        });
        return changes;
    }

    /**
     * Kaydı değiştirmek üzere kilitler: önce eski ve istenen kasalar tek çağrıda, sonra kaydın
     * kendisi. Kayıtta olmayan kasalara yetki kilitten önce de sorulur; kilitten sonra
     * {@link #update} hepsine yeniden sorar. Kayıt yeniden okunur; kilit beklenirken iptal
     * edilmiş, bankaya bağlanmış ya da başka kasaya taşınmış olabilir.
     *
     * <p>Tahsilatın planı da kilitlenir, kalanı değişebilir. Plan kilitliyken tahsilatları
     * eklenemez ve değişemez.</p>
     *
     * @param withCollections planın tahsilatları da kilitlensin: iptal, peşinatı da iptal edebilir
     */
    private LedgerEntry lockForChange(Long id, Long version, boolean withCollections,
                                      Long... requestedRegisterIds) {
        LedgerEntry entry = access.visibleEntry(id);
        List<LedgerEntry> changing = Stream.concat(Stream.of(entry),
                withCollections ? instalments.collectionsOf(entry).stream() : Stream.empty()).toList();
        Set<Long> current = registerIdsOf(changing);
        Set<Long> requested = Stream.of(requestedRegisterIds).filter(Objects::nonNull).collect(Collectors.toSet());
        // Sürümden önce: görünmeyen kasa, olmayan kasayla aynı cevabı vermeli. Kayıtta zaten duran
        // kasa sorulmaz; aktarımın görünmeyen yanını geri gönderen, kaydın kilit sebebini almalı.
        requested.stream().filter(registerId -> !current.contains(registerId))
                .forEach(registerId -> drafts.writableRegister(entry.getType(), registerId));
        Set<Long> locked = Stream.concat(current.stream(), requested.stream()).collect(Collectors.toSet());
        cashBalance.lock(locked.toArray(Long[]::new));
        // Yüklenmemiş plan tazelenmez ve kilitlenmezdi; önce okunur.
        Stream<LedgerEntry> plan = entry.getPlan() == null ? Stream.empty()
                : entryRepository.findById(entry.getPlan().getId()).stream();
        Stream.concat(plan, changing.stream()).sorted(Comparator.comparing(LedgerEntry::getId))
                .forEach(row -> entityManager.refresh(row, LockModeType.PESSIMISTIC_WRITE));
        // Plan kilitlenirken tahsilatları değişmiş olabilir; yeni tahsilatın kasası kilitli değildir.
        if (!locked.containsAll(registerIdsOf(changing))
                || withCollections && !changing.containsAll(instalments.collectionsOf(entry))) {
            throw stale();
        }
        requireUnlocked(entry, "");
        if (!entry.getVersion().equals(version)) {
            throw stale();
        }
        return entry;
    }

    private static Set<Long> registerIdsOf(List<LedgerEntry> entries) {
        return entries.stream().flatMap(entry -> registersOf(entry).stream()).map(CashRegister::getId)
                .collect(Collectors.toSet());
    }

    private void requireUnlocked(LedgerEntry entry, String messagePrefix) {
        locks.lockOf(entry, locks.factsFor(List.of(entry))).ifPresent(lock -> {
            throw new WarehouseManagementException(lock.code(), messagePrefix + lock.message());
        });
    }

    /** Kapalı güne yeni kayıt girilmez, ama yöneten kişi var olanı düzeltir. */
    private void requireOpenOrManaged(CashRegister register, LocalDate date) {
        if (access.levelFor(register.getBranch().getId()).filter(level -> level == LedgerLevel.MANAGE).isEmpty()) {
            cashBalance.assertUnlocked(register.getId(), date);
        }
    }

    /**
     * Değişen nakit için gün sonu farklarını yeniden hesaplar, sonra eksiye düşme denetimi yapar.
     * Aktarımın girdiği kasa da azalabildiği için dokunulan her kasaya bakılır.
     */
    private void settleCash(List<CashRegister> registers, LocalDate oneDay, LocalDate otherDay) {
        LocalDate first = oneDay.isBefore(otherDay) ? oneDay : otherDay;
        LocalDate last = oneDay.isBefore(otherDay) ? otherDay : oneDay;
        registers.stream().map(CashRegister::getId).distinct().forEach(registerId -> {
            closings.recalculate(registerId, first, last);
            cashBalance.assertNeverNegative(registerId, first);
        });
    }

    /** Yetkisi sonradan kaldırılan kişi, eski isteğini yineleyerek kaydı okuyamaz. */
    private Optional<LedgerEntryDto> replay(UUID requestId) {
        return entryRepository.findByCreatedByAndRequestId(CurrentUser.usernameOrSystem(), requestId)
                .map(entry -> {
                    if (entry.getType() == LedgerEntryType.BANK_SETTLEMENT) {
                        throw requestIdTaken();
                    }
                    return mapper.toDto(access.visibleEntry(entry.getId()));
                });
    }

    private LedgerEntryDto insert(LedgerEntryRequest request) {
        LedgerEntryType type = required(request.type(), "Tür");
        LedgerEntryDrafts.requireFieldsOf(type, request, request.planId() != null);
        LedgerEntryDrafts.requirePlanFieldsOf(type, request);

        if (!LedgerEntryDrafts.hasStore(type)) {
            access.requireAdmin();
        }
        CashRegister register = drafts.registerOf(type, request);
        CashRegister counter = type == LedgerEntryType.REGISTER_TRANSFER
                ? drafts.writableRegister(type, request.counterRegisterId()) : null;
        Branch branch = drafts.branchOf(type, request);
        if (request.planId() != null) {
            instalments.visiblePlan(request.planId());
        }
        cashBalance.lock(register == null ? null : register.getId(), counter == null ? null : counter.getId());
        // Kilidi beklerken kasa, kişinin yetkisi olmayan bir mağazaya taşınmış olabilir.
        Stream.of(register, counter).filter(Objects::nonNull)
                .forEach(locked -> drafts.writableRegister(type, locked.getId()));
        // Kilidi beklerken aynı istek kaydedilmiş olabilir.
        Optional<LedgerEntryDto> saved = replay(request.requestId());
        if (saved.isPresent()) {
            return saved.get();
        }

        LedgerEntry plan = request.planId() == null ? null : instalments.lockVisiblePlan(request.planId());
        LedgerEntry entry = drafts.draft(type, request, register, counter, branch, null);
        if (plan != null) {
            instalments.requireCollectable(plan, entry, null);
            entry.setPlan(plan);
        }
        entry.setRequestId(request.requestId());
        entry.setCreatedBy(CurrentUser.usernameOrSystem());
        entry.setCreatedAt(clock.now());
        entry.setSearchText(LedgerEntryDrafts.searchText(entry));
        registersOf(entry).forEach(r -> cashBalance.assertUnlocked(r.getId(), entry.getEntryDate()));
        Optional<NewPlan> newPlan = entry.isInstalmentPlan() ? Optional.of(instalments.newPlan(entry, request))
                : Optional.empty();
        entryRepository.saveAndFlush(entry);
        history.record(LedgerHistoryService.ENTRY, entry.getId(), LedgerHistoryService.CREATE, null, null,
                LedgerEntrySnapshot.of(entry));
        newPlan.ifPresent(details -> instalments.save(entry, details));
        if (register != null) {
            // Aktarımın girdiği kasa yalnızca artar; denetlenecek olan çıkış kasasıdır.
            cashBalance.assertNeverNegative(register.getId(), entry.getEntryDate());
        }
        return mapper.toDto(entry);
    }

    /** Taslaktaki değiştirilebilir alanları kayda geçirir. */
    private static void copy(LedgerEntry draft, LedgerEntry entry) {
        entry.setRegister(draft.getRegister());
        entry.setBranch(draft.getBranch());
        entry.setCounterRegister(draft.getCounterRegister());
        entry.setEntryDate(draft.getEntryDate());
        entry.setMethod(draft.getMethod());
        entry.setAmount(draft.getAmount());
        entry.setBank(draft.getBank());
        entry.setCategory(draft.getCategory());
        entry.setDescription(draft.getDescription());
        entry.setCounterBank(draft.getCounterBank());
        entry.setExpectedCommission(draft.getExpectedCommission());
        entry.setCustomerName(draft.getCustomerName());
        entry.setCustomerPhone(draft.getCustomerPhone());
    }

    private static WarehouseManagementException stale() {
        return new WarehouseManagementException(ErrorCode.LEDGER_STALE, STALE);
    }
}
