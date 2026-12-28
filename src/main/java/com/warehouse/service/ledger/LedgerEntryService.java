package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Deftere hareket ekler. Test veritabanında V119'un kısıtları olmadığı için kurallar burada
 * denetlenir.
 *
 * <p>Sıra önemlidir: yetki, kasa kilidi, istek kimliği, gün kilidi, kayıt, eksiye düşme
 * denetimi. İşlem {@code @Transactional} yerine elle açılır: tekil kısıta takılan işlem yalnızca
 * geri alınabilir, ilk kayıt ancak yeni bir işlemde okunur.</p>
 */
@Service
public class LedgerEntryService {

    private static final int MAX_DESCRIPTION_LENGTH = 300;
    private static final int MAX_DECIMALS = 2;
    /** NUMERIC(14,2) sütununa sığmayan ilk tutar. */
    private static final BigDecimal AMOUNT_LIMIT = BigDecimal.TEN.pow(12);

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;
    private final CashRegisterRepository registerRepository;
    private final BankRepository bankRepository;
    private final ExpenseCategoryRepository categoryRepository;
    private final TransactionTemplate transaction;

    public LedgerEntryService(LedgerAccess access, CashBalanceService cashBalance, LedgerClock clock,
                              LedgerEntryRepository entryRepository, CashRegisterRepository registerRepository,
                              BankRepository bankRepository, ExpenseCategoryRepository categoryRepository,
                              PlatformTransactionManager transactionManager) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.clock = clock;
        this.entryRepository = entryRepository;
        this.registerRepository = registerRepository;
        this.bankRepository = bankRepository;
        this.categoryRepository = categoryRepository;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Aynı kişinin aynı {@code requestId} ile gönderdiği istek, içeriği farklı olsa da ilk
     * açılan kaydı döndürür. Başka bir işlemin içinden çağrılmamalıdır.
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

    private Optional<LedgerEntryDto> replay(UUID requestId) {
        return entryRepository.findByCreatedByAndRequestId(CurrentUser.usernameOrSystem(), requestId)
                .map(entry -> {
                    requireStillVisible(entry);
                    return toDto(entry);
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

        LedgerEntry entry = newEntry(type, request, register, counter);
        registersOf(entry).forEach(r -> cashBalance.assertUnlocked(r.getId(), entry.getEntryDate()));
        entryRepository.saveAndFlush(entry);
        if (register != null) {
            // Aktarımın girdiği kasa yalnızca artar; denetlenecek olan çıkış kasasıdır.
            cashBalance.assertNeverNegative(register.getId(), entry.getEntryDate());
        }
        return toDto(entry);
    }

    private LedgerEntry newEntry(LedgerEntryType type, LedgerEntryRequest request,
                                 CashRegister register, CashRegister counter) {
        LedgerEntry entry = new LedgerEntry();
        entry.setRegister(register);
        entry.setCounterRegister(counter);
        entry.setEntryDate(validDate(request.date(), registersOf(entry)));
        registersOf(entry).forEach(LedgerEntryService::requireActive);

        entry.setType(type);
        entry.setMethod(request.method());
        entry.setAmount(validAmount(request.amount()));
        entry.setBank(request.bankId() == null ? null : activeBank(request.bankId()));
        entry.setCategory(request.categoryId() == null ? null : activeCategory(request.categoryId()));
        entry.setDescription(validDescription(type, request.description()));
        entry.setRequestId(request.requestId());
        entry.setCreatedBy(CurrentUser.usernameOrSystem());
        entry.setCreatedAt(clock.now());
        entry.setSearchText(TurkishText.normalizeForSearch(entry.getDescription(),
                entry.getCategory() == null ? null : entry.getCategory().getName(), entry.getCreatedBy()));
        return entry;
    }

    /** Kaydın dokunduğu kasalar: hiç, bir ya da aktarımda iki. */
    private static List<CashRegister> registersOf(LedgerEntry entry) {
        return Stream.of(entry.getRegister(), entry.getCounterRegister()).filter(Objects::nonNull).toList();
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
        if (entry.getRegister() == null) {
            access.requireAdmin();
        } else {
            access.require(entry.getRegister().getBranch().getId(), LedgerLevel.VIEW);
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
        return access.levelFor(register.getBranch().getId())
                .filter(level -> level.covers(LedgerLevel.MANAGE))
                .isPresent();
    }

    private static void requireActive(CashRegister register) {
        Branch branch = register.getBranch();
        if (!register.isActive() || !branch.isActive()) {
            throw invalid("Pasif kasaya ya da mağazaya kayıt girilemez. Etkin bir kasa seçin.");
        }
    }

    private Bank activeBank(Long id) {
        Bank bank = found(bankRepository.findById(id));
        if (!bank.isActive()) {
            throw invalid("Pasif banka seçilemez. Etkin bir banka seçin.");
        }
        return bank;
    }

    private ExpenseCategory activeCategory(Long id) {
        ExpenseCategory category = found(categoryRepository.findById(id));
        if (!category.isActive()) {
            throw invalid("Pasif gider türü seçilemez. Etkin bir gider türü seçin.");
        }
        return category;
    }

    private static BigDecimal validAmount(BigDecimal amount) {
        required(amount, "Tutar");
        if (amount.signum() <= 0 || amount.compareTo(AMOUNT_LIMIT) >= 0
                || amount.stripTrailingZeros().scale() > MAX_DECIMALS) {
            throw invalid("Tutar sıfırdan büyük ve en fazla iki ondalıklı olmalıdır. Tutarı düzeltin.");
        }
        return amount.setScale(MAX_DECIMALS);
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

    private static LedgerEntryDto toDto(LedgerEntry entry) {
        CashRegister register = entry.getRegister();
        Branch branch = register == null ? null : register.getBranch();
        CashRegister counter = entry.getCounterRegister();
        Bank bank = entry.getBank();
        ExpenseCategory category = entry.getCategory();
        LedgerEntry settlement = entry.getSettlement();
        return new LedgerEntryDto(entry.getId(), entry.getType(), entry.getMethod(), entry.getEntryDate(),
                entry.getCreatedAt(), entry.getAmount(),
                branch == null ? null : branch.getId(), branch == null ? null : branch.getName(),
                register == null ? null : register.getId(), register == null ? null : register.getName(),
                counter == null ? null : counter.getId(), counter == null ? null : counter.getName(),
                bank == null ? null : bank.getId(), bank == null ? null : bank.getName(),
                category == null ? null : category.getId(), category == null ? null : category.getName(),
                entry.getDescription(), settlement != null, settlement == null ? null : settlement.getId(),
                entry.getCommission().setScale(MAX_DECIMALS), entry.getRefundDeducted().setScale(MAX_DECIMALS),
                entry.getCreatedBy(), entry.getCancelledAt(), entry.getCancelledBy(), entry.getCancelReason(),
                entry.getVersion());
    }
}
