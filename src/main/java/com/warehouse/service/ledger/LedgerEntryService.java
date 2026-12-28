package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.dto.ledger.LedgerHistoryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.util.CurrentUser;
import com.warehouse.util.TurkishText;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.warehouse.service.ledger.LedgerEntryLocks.registersOf;

/**
 * Deftere hareket ekler, düzeltir ve iptal eder; hiçbir satır silinmez. Test veritabanında
 * V119'un kısıtları olmadığı için kurallar burada denetlenir.
 *
 * <p>Sıra önemlidir: yetki, kasa kilidi, istek kimliği, gün kilidi, kayıt, eksiye düşme
 * denetimi. İşlem {@code @Transactional} yerine elle açılır: tekil kısıta takılan işlem yalnızca
 * geri alınabilir, ilk kayıt ancak yeni bir işlemde okunur.</p>
 *
 * <p>Düzeltme ve iptalde sıra: görünürlük, eski ve yeni kasaların kilidi, kaydın kilitlenip
 * yeniden okunması, sonra bütün denetimler. Kilitten önce okunan kayda güvenilmez.</p>
 */
@Service
public class LedgerEntryService {

    private static final int MAX_DESCRIPTION_LENGTH = 300;
    private static final String STALE = "Bu kayıt siz açtıktan sonra değişti. Yenileyip tekrar deneyin.";

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;
    private final CashRegisterRepository registerRepository;
    private final BankRepository bankRepository;
    private final ExpenseCategoryRepository categoryRepository;
    private final LedgerHistoryService history;
    private final LedgerEntryLocks locks;
    private final LedgerEntryMapper mapper;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    public LedgerEntryService(LedgerAccess access, CashBalanceService cashBalance, LedgerClock clock,
                              LedgerEntryRepository entryRepository, CashRegisterRepository registerRepository,
                              BankRepository bankRepository, ExpenseCategoryRepository categoryRepository,
                              LedgerHistoryService history, LedgerEntryLocks locks, LedgerEntryMapper mapper,
                              EntityManager entityManager,
                              PlatformTransactionManager transactionManager) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.clock = clock;
        this.entryRepository = entryRepository;
        this.registerRepository = registerRepository;
        this.bankRepository = bankRepository;
        this.categoryRepository = categoryRepository;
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
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LedgerEntryDto update(Long id, LedgerEntryRequest request) {
        LedgerEntry entry = lockForChange(id, request.version(), request.registerId(), request.counterRegisterId());
        if (required(request.type(), "Tür") != entry.getType()) {
            throw invalid("Kaydın türü değiştirilemez. Kaydı iptal edip yenisini girin.");
        }
        requireFieldsOf(entry.getType(), request);
        CashRegister register = request.registerId() == null ? null : writableRegister(request.registerId());
        CashRegister counter = request.counterRegisterId() == null ? null
                : writableRegister(request.counterRegisterId());
        LedgerEntry draft = draft(entry.getType(), request, register, counter, entry);
        registersOf(draft).forEach(r -> cashBalance.assertUnlocked(r.getId(), draft.getEntryDate()));

        LedgerEntrySnapshot before = LedgerEntrySnapshot.of(entry);
        List<CashRegister> touched = Stream.concat(registersOf(entry).stream(), registersOf(draft).stream())
                .toList();
        LocalDate from = entry.getEntryDate().isBefore(draft.getEntryDate())
                ? entry.getEntryDate() : draft.getEntryDate();
        copy(draft, entry);
        LedgerEntrySnapshot after = LedgerEntrySnapshot.of(entry);
        if (!before.equals(after)) {
            entry.setSearchText(searchText(entry));
            entry.setUpdatedAt(clock.now());
            entryRepository.saveAndFlush(entry);
            assertNeverNegative(touched, from);
            history.record(LedgerHistoryService.ENTRY, id, LedgerHistoryService.UPDATE, null, before, after);
        }
        return mapper.toDto(entry);
    }

    /** Kayıt silinmez; toplamlardan ve kasadan çıkar, sebebiyle birlikte durur. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public LedgerEntryDto cancel(Long id, CancelRequest request) {
        String reason = validReason(request.reason());
        LedgerEntry entry = lockForChange(id, request.version());
        LedgerEntrySnapshot before = LedgerEntrySnapshot.of(entry);
        entry.setCancelledAt(clock.now());
        entry.setCancelledBy(CurrentUser.usernameOrSystem());
        entry.setCancelReason(reason);
        entryRepository.saveAndFlush(entry);
        assertNeverNegative(registersOf(entry), entry.getEntryDate());
        history.record(LedgerHistoryService.ENTRY, id, LedgerHistoryService.CANCEL, reason, before, null);
        return mapper.toDto(entry);
    }

    /** Eskiden yeniye. Görünmeyen mağazanın kasa adı geçmişte de verilmez. */
    @Transactional(readOnly = true)
    public List<LedgerHistoryDto> history(Long id) {
        visibleEntry(id);
        Set<Long> visible = access.levels().keySet();
        List<LedgerHistoryDto> changes = history.list(LedgerHistoryService.ENTRY, id);
        changes.forEach(change -> {
            LedgerEntrySnapshot.hideRegisterNames(change.before(), visible);
            LedgerEntrySnapshot.hideRegisterNames(change.after(), visible);
        });
        return changes;
    }

    /**
     * Kaydı değiştirmek üzere kilitler: önce eski ve yeni kasalar tek çağrıda, sonra kaydın
     * kendisi. İstenen yeni kasalara yetki kilitten önce de sorulur; kilitten sonra
     * {@link #update} yeniden sorar. Kayıt yeniden okunur; kilit beklenirken iptal edilmiş, bankaya bağlanmış ya da
     * başka kasaya taşınmış olabilir.
     */
    private LedgerEntry lockForChange(Long id, Long version, Long... newRegisterIds) {
        LedgerEntry entry = visibleEntry(id);
        // Sürümden önce: görünmeyen kasa, olmayan kasayla aynı cevabı vermeli.
        Stream.of(newRegisterIds).filter(Objects::nonNull).forEach(this::writableRegister);
        Set<Long> locked = Stream.concat(registersOf(entry).stream().map(CashRegister::getId),
                        Stream.of(newRegisterIds))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        cashBalance.lock(locked.toArray(Long[]::new));
        entityManager.refresh(entry, LockModeType.PESSIMISTIC_WRITE);
        if (!registersOf(entry).stream().map(CashRegister::getId).allMatch(locked::contains)) {
            throw stale();
        }
        locks.lockOf(entry, locks.currentFacts()).ifPresent(lock -> {
            throw new WarehouseManagementException(lock.code(), lock.message());
        });
        if (!entry.getVersion().equals(version)) {
            throw stale();
        }
        return entry;
    }

    /**
     * Kasalı kayıt, kasalarından birinin mağazası görünüyorsa görünür; kasasız kayıt yalnızca
     * yöneticiye. Görünmeyen kayıt "bulunamadı" der.
     */
    private LedgerEntry visibleEntry(Long id) {
        LedgerEntry entry = found(entryRepository.findById(id));
        requireStillVisible(entry);
        return entry;
    }

    /** Aktarımın girdiği kasa da azalabildiği için dokunulan her kasaya bakılır. */
    private void assertNeverNegative(List<CashRegister> registers, LocalDate from) {
        registers.stream().map(CashRegister::getId).distinct()
                .forEach(registerId -> cashBalance.assertNeverNegative(registerId, from));
    }

    private Optional<LedgerEntryDto> replay(UUID requestId) {
        return entryRepository.findByCreatedByAndRequestId(CurrentUser.usernameOrSystem(), requestId)
                .map(entry -> {
                    requireStillVisible(entry);
                    return mapper.toDto(entry);
                });
    }

    private LedgerEntryDto insert(LedgerEntryRequest request) {
        LedgerEntryType type = required(request.type(), "Tür");
        requireFieldsOf(type, request);

        CashRegister register = null;
        CashRegister counter = null;
        if (type == LedgerEntryType.OPENING_RECEIVABLE) {
            access.requireAdmin();
        } else {
            register = writableRegister(request.registerId());
            if (type == LedgerEntryType.REGISTER_TRANSFER) {
                counter = writableRegister(request.counterRegisterId());
            }
        }
        cashBalance.lock(request.registerId(), request.counterRegisterId());
        // Kilidi beklerken aynı istek kaydedilmiş olabilir.
        Optional<LedgerEntryDto> saved = replay(request.requestId());
        if (saved.isPresent()) {
            return saved.get();
        }

        LedgerEntry entry = draft(type, request, register, counter, null);
        entry.setRequestId(request.requestId());
        entry.setCreatedBy(CurrentUser.usernameOrSystem());
        entry.setCreatedAt(clock.now());
        entry.setSearchText(searchText(entry));
        registersOf(entry).forEach(r -> cashBalance.assertUnlocked(r.getId(), entry.getEntryDate()));
        entryRepository.saveAndFlush(entry);
        if (register != null) {
            // Aktarımın girdiği kasa yalnızca artar; denetlenecek olan çıkış kasasıdır.
            cashBalance.assertNeverNegative(register.getId(), entry.getEntryDate());
        }
        return mapper.toDto(entry);
    }

    /**
     * İsteğin denetlenmiş hâli; kaydedilmez. Bütün denetimler geçmeden var olan kayda dokunulmaz.
     *
     * @param current düzeltilen kayıt, girişte {@code null}; onda zaten duran pasif kasa, mağaza,
     *                banka ve gider türü kalabilir, başka bir pasife geçilemez
     */
    private LedgerEntry draft(LedgerEntryType type, LedgerEntryRequest request,
                              CashRegister register, CashRegister counter, LedgerEntry current) {
        LedgerEntry entry = new LedgerEntry();
        entry.setRegister(register);
        entry.setCounterRegister(counter);
        entry.setEntryDate(validDate(request.date(), registersOf(entry)));
        requireActive(register, current == null ? null : current.getRegister());
        requireActive(counter, current == null ? null : current.getCounterRegister());

        entry.setType(type);
        entry.setMethod(request.method());
        entry.setAmount(validAmount(request.amount()));
        entry.setBank(bankFor(request.bankId(), current == null ? null : current.getBank()));
        entry.setCategory(categoryFor(request.categoryId(), current == null ? null : current.getCategory()));
        entry.setDescription(validDescription(type, request.description()));
        return entry;
    }

    /** Taslaktaki değiştirilebilir alanları kayda geçirir. */
    private static void copy(LedgerEntry draft, LedgerEntry entry) {
        entry.setRegister(draft.getRegister());
        entry.setCounterRegister(draft.getCounterRegister());
        entry.setEntryDate(draft.getEntryDate());
        entry.setMethod(draft.getMethod());
        entry.setAmount(draft.getAmount());
        entry.setBank(draft.getBank());
        entry.setCategory(draft.getCategory());
        entry.setDescription(draft.getDescription());
    }

    private static String searchText(LedgerEntry entry) {
        return TurkishText.normalizeForSearch(entry.getDescription(),
                entry.getCategory() == null ? null : entry.getCategory().getName(), entry.getCreatedBy());
    }

    /** Türün istediği alan boş, istemediği alan dolu olamaz. */
    private static void requireFieldsOf(LedgerEntryType type, LedgerEntryRequest request) {
        boolean hasMethod = type == LedgerEntryType.SALE || type == LedgerEntryType.EXPENSE;
        boolean needsBank = switch (type) {
            case SALE, EXPENSE -> request.method() != null && request.method() != LedgerPaymentMethod.CASH;
            case BANK_DEPOSIT, OPENING_RECEIVABLE -> true;
            case CASH_IN, CASH_OUT, REGISTER_TRANSFER -> false;
            case BANK_SETTLEMENT, COUNT_SURPLUS, COUNT_SHORTAGE ->
                    throw invalid("Bu hareket türü buradan girilemez.");
        };
        requireField(request.registerId(), type != LedgerEntryType.OPENING_RECEIVABLE, "Kasa");
        requireField(request.method(), hasMethod, "Ödeme şekli");
        requireField(request.bankId(), needsBank, "Banka");
        requireField(request.categoryId(), type == LedgerEntryType.EXPENSE, "Gider türü");
        requireField(request.counterRegisterId(), type == LedgerEntryType.REGISTER_TRANSFER, "Hedef kasa");
        if (type == LedgerEntryType.REGISTER_TRANSFER && request.registerId().equals(request.counterRegisterId())) {
            throw invalid("Aktarım aynı kasaya yapılamaz. Farklı bir hedef kasa seçin.");
        }
    }

    private static void requireField(Object value, boolean expected, String name) {
        if (expected) {
            required(value, name);
        } else if (value != null) {
            throw invalid("Bu hareket türünde " + name + " alanı kullanılmaz. Alanı boş bırakın.");
        }
    }

    private CashRegister writableRegister(Long id) {
        CashRegister register = found(registerRepository.findById(id));
        access.require(register.getBranch().getId(), LedgerLevel.RECORD);
        return register;
    }

    /** Yetkisi sonradan kaldırılan kişi, eski isteğini yineleyerek kaydı okuyamaz. */
    private void requireStillVisible(LedgerEntry entry) {
        boolean visible = access.isAdmin() || registersOf(entry).stream()
                .anyMatch(register -> hasLevel(register, LedgerLevel.VIEW));
        if (!visible) {
            throw new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }

    private LocalDate validDate(LocalDate requested, List<CashRegister> registers) {
        LocalDate date = required(requested, "Tarih");
        LocalDate today = clock.today();
        if (date.isAfter(today)) {
            throw invalid("İleri tarihli kayıt girilemez. Bugünü ya da geçmiş bir günü seçin.");
        }
        if (registers.stream().anyMatch(register -> date.isBefore(register.getOpeningDate()))) {
            throw invalid("Kasanın açılış tarihinden önceye kayıt girilemez. Daha yeni bir tarih seçin.");
        }
        if (date.isBefore(today) && !registers.stream().allMatch(this::isManaged)) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                    "Geçmiş güne yalnızca yönetme yetkisi olan kişi kayıt girebilir.");
        }
        return date;
    }

    private boolean isManaged(CashRegister register) {
        return hasLevel(register, LedgerLevel.MANAGE);
    }

    private boolean hasLevel(CashRegister register, LedgerLevel required) {
        return access.levelFor(register.getBranch().getId())
                .filter(level -> level.covers(required))
                .isPresent();
    }

    /** Kayıtta zaten duran kasa olduğu gibi kalır; mağaza değişmiyorsa onun pasifliği engel değildir. */
    private static void requireActive(CashRegister register, CashRegister current) {
        if (register == null || current != null && register.getId().equals(current.getId())) {
            return;
        }
        boolean sameBranch = current != null
                && register.getBranch().getId().equals(current.getBranch().getId());
        if (!register.isActive() || !sameBranch && !register.getBranch().isActive()) {
            throw invalid("Pasif kasaya ya da mağazaya kayıt girilemez. Etkin bir kasa seçin.");
        }
    }

    private Bank bankFor(Long id, Bank current) {
        if (id == null) {
            return null;
        }
        Bank bank = found(bankRepository.findById(id));
        if (!bank.isActive() && (current == null || !current.getId().equals(id))) {
            throw invalid("Pasif banka seçilemez. Etkin bir banka seçin.");
        }
        return bank;
    }

    private ExpenseCategory categoryFor(Long id, ExpenseCategory current) {
        if (id == null) {
            return null;
        }
        ExpenseCategory category = found(categoryRepository.findById(id));
        if (!category.isActive() && (current == null || !current.getId().equals(id))) {
            throw invalid("Pasif gider türü seçilemez. Etkin bir gider türü seçin.");
        }
        return category;
    }

    private static BigDecimal validAmount(BigDecimal amount) {
        required(amount, "Tutar");
        if (amount.signum() <= 0 || !LedgerAmounts.isStorable(amount)) {
            throw invalid("Tutar sıfırdan büyük ve en fazla iki ondalıklı olmalıdır. Tutarı düzeltin.");
        }
        return amount.setScale(LedgerAmounts.DECIMALS);
    }

    private static String validDescription(LedgerEntryType type, String raw) {
        String description = raw == null || raw.isBlank() ? null : raw.strip();
        if (type == LedgerEntryType.CASH_IN || type == LedgerEntryType.CASH_OUT) {
            required(description, "Açıklama");
        }
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw invalid("Açıklama en fazla " + MAX_DESCRIPTION_LENGTH + " karakter olabilir. Kısaltın.");
        }
        return description;
    }

    private static String validReason(String raw) {
        String reason = required(raw == null || raw.isBlank() ? null : raw.strip(), "Sebep");
        if (reason.length() > MAX_DESCRIPTION_LENGTH) {
            throw invalid("Sebep en fazla " + MAX_DESCRIPTION_LENGTH + " karakter olabilir. Kısaltın.");
        }
        return reason;
    }

    private static WarehouseManagementException stale() {
        return new WarehouseManagementException(ErrorCode.LEDGER_STALE, STALE);
    }

    private static <T> T required(T value, String field) {
        if (value == null) {
            throw new WarehouseManagementException(ErrorCode.REQUIRED_FIELD_MISSING, field);
        }
        return value;
    }

    private static <T> T found(Optional<T> record) {
        return record.orElseThrow(() -> new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private static WarehouseManagementException invalid(String message) {
        return new WarehouseManagementException(ErrorCode.INVALID_VALUE, message);
    }
}
