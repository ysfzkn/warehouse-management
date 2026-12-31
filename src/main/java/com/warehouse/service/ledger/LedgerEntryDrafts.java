package com.warehouse.service.ledger;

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
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.util.TurkishText;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;

import static com.warehouse.service.ledger.LedgerChecks.MAX_TEXT_LENGTH;
import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.required;
import static com.warehouse.service.ledger.LedgerChecks.validAmount;
import static com.warehouse.service.ledger.LedgerEntryLocks.branchesOf;
import static com.warehouse.service.ledger.LedgerEntryLocks.registersOf;

/**
 * Hareket isteğini denetler ve kaydedilmemiş bir harekete çevirir. Test veritabanında migration
 * kısıtları olmadığı için alan kuralları burada denetlenir; plan ve kilit kuralları değil.
 */
@Component
public class LedgerEntryDrafts {

    private static final int MAX_CUSTOMER_NAME = 120;
    private static final int MAX_CUSTOMER_PHONE = 20;
    private static final String CUSTOMER_NAME = "Müşteri adı";
    private static final String CUSTOMER_PHONE = "Müşteri telefonu";
    /** Ne olduğu türünden anlaşılmayan hareketler; açıklama zorunludur. */
    private static final Set<LedgerEntryType> DESCRIBED = EnumSet.of(LedgerEntryType.CASH_IN,
            LedgerEntryType.CASH_OUT, LedgerEntryType.BANK_IN, LedgerEntryType.BANK_OUT);

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final BranchRepository branchRepository;
    private final CashRegisterRepository registerRepository;
    private final BankRepository bankRepository;
    private final ExpenseCategoryRepository categoryRepository;

    public LedgerEntryDrafts(LedgerAccess access, LedgerClock clock, BranchRepository branchRepository,
                             CashRegisterRepository registerRepository, BankRepository bankRepository,
                             ExpenseCategoryRepository categoryRepository) {
        this.access = access;
        this.clock = clock;
        this.branchRepository = branchRepository;
        this.registerRepository = registerRepository;
        this.bankRepository = bankRepository;
        this.categoryRepository = categoryRepository;
    }

    /**
     * İsteğin denetlenmiş hâli; kaydedilmez. Hangi alanların dolu olacağına {@link #requireFieldsOf}
     * önceden bakmış olmalıdır. Bütün denetimler geçmeden var olan kayda dokunulmaz.
     *
     * @param register nakit hareketinin ve taksitli satışın kasası, ötekilerde {@code null}
     * @param branch   kasasız hareketin mağazası, yoksa {@code null}
     * @param current düzeltilen kayıt, girişte {@code null}; onda zaten duran pasif kasa, mağaza,
     *                banka ve gider türü kalabilir, başka bir pasife geçilemez
     */
    LedgerEntry draft(LedgerEntryType type, LedgerEntryRequest request, CashRegister register, CashRegister counter,
                      Branch branch, LedgerEntry current) {
        LedgerEntry entry = new LedgerEntry();
        entry.setRegister(register);
        entry.setCounterRegister(counter);
        entry.setBranch(branch);
        entry.setType(type);
        entry.setMethod(request.method());
        entry.setEntryDate(validDate(request.date(), entry));
        // Eski kart kaydında kalan kasa sayılmaz; nakde çevrilirken pasif kasa seçilemez.
        requireActive(register, current == null || !current.usesRegister() ? null : current.getRegister());
        requireActive(counter, current == null ? null : current.getCounterRegister());
        requireActive(branch, current == null ? null : current.ownerBranch());

        entry.setAmount(validAmount(request.amount()));
        entry.setBank(bankFor(request.bankId(), current == null ? null : current.getBank()));
        entry.setCategory(categoryFor(request.categoryId(), current == null ? null : current.getCategory()));
        entry.setDescription(validDescription(type, request.description()));
        entry.setCounterBank(bankFor(request.counterBankId(), current == null ? null : current.getCounterBank()));
        entry.setExpectedCommission(validCommission(request.expectedCommission(), entry.getAmount()));
        entry.setCustomerName(validCustomerText(request.customerName(), MAX_CUSTOMER_NAME, CUSTOMER_NAME));
        entry.setCustomerPhone(validCustomerText(request.customerPhone(), MAX_CUSTOMER_PHONE, CUSTOMER_PHONE));
        return entry;
    }

    static String searchText(LedgerEntry entry) {
        return TurkishText.normalizeForSearch(entry.getDescription(),
                entry.getCategory() == null ? null : entry.getCategory().getName(), entry.getCreatedBy(),
                entry.getCustomerName(), entry.getCustomerPhone());
    }

    /**
     * Türün istediği alan boş, istemediği alan dolu olamaz.
     *
     * @param planned tahsilat bir taksit planına sayılıyor; müşterisi istekten değil plandan okunur
     */
    static void requireFieldsOf(LedgerEntryType type, LedgerEntryRequest request, boolean planned) {
        boolean hasMethod = type == LedgerEntryType.SALE || type == LedgerEntryType.EXPENSE
                || type == LedgerEntryType.INSTALMENT_COLLECTION;
        boolean needsBank = switch (type) {
            case SALE, EXPENSE, INSTALMENT_COLLECTION -> request.method() != null
                    && request.method().isThroughBank();
            case BANK_DEPOSIT, OPENING_RECEIVABLE, BANK_TRANSFER, BANK_IN, BANK_OUT -> true;
            case CASH_IN, CASH_OUT, REGISTER_TRANSFER, OPENING_INSTALMENT -> false;
            case BANK_SETTLEMENT, COUNT_SURPLUS, COUNT_SHORTAGE ->
                    throw invalid("Bu hareket türü buradan girilemez.");
        };
        if (request.method() == LedgerPaymentMethod.INSTALMENT && type != LedgerEntryType.SALE) {
            throw invalid("Taksitli ödeme yalnızca satışta seçilir. Başka bir ödeme şekli seçin.");
        }
        if (request.method() == LedgerPaymentMethod.BANK && type != LedgerEntryType.EXPENSE) {
            throw invalid("Bankadan ödenen yalnızca giderde seçilir. Başka bir ödeme şekli seçin.");
        }
        requirePlace(type, request);
        requireField(request.method(), hasMethod, "Ödeme şekli");
        requireField(request.bankId(), needsBank, "Banka");
        requireField(request.categoryId(), type == LedgerEntryType.EXPENSE, "Gider türü");
        requireField(request.counterRegisterId(), type == LedgerEntryType.REGISTER_TRANSFER, "Hedef kasa");
        requireField(request.counterBankId(), type == LedgerEntryType.BANK_TRANSFER, "Paranın gireceği banka");
        requireCustomerFields(type, request, planned);
        if (type == LedgerEntryType.REGISTER_TRANSFER && request.registerId().equals(request.counterRegisterId())) {
            throw invalid("Aktarım aynı kasaya yapılamaz. Farklı bir hedef kasa seçin.");
        }
        if (type == LedgerEntryType.BANK_TRANSFER && request.bankId().equals(request.counterBankId())) {
            throw invalid("Virman aynı bankaya yapılamaz. Paranın gireceği farklı bir banka seçin.");
        }
        if (request.expectedCommission() != null
                && (request.method() != LedgerPaymentMethod.CARD || type == LedgerEntryType.EXPENSE)) {
            throw invalid("Beklenen kesinti yalnızca kartla alınan parada yazılır. Kesintiyi boş bırakın.");
        }
    }

    /** Kasasız harekette mağaza yeter; eski ekran onun yerine kasa gönderir. */
    private static void requirePlace(LedgerEntryType type, LedgerEntryRequest request) {
        if (hasStore(type) && !LedgerEntry.usesRegister(type, request.method())) {
            required(request.branchId() == null ? request.registerId() : request.branchId(), "Mağaza");
        } else {
            requireField(request.registerId(), hasStore(type), "Kasa");
            requireField(request.branchId(), false, "Mağaza");
        }
    }

    private static void requireField(Object value, boolean expected, String name) {
        if (expected) {
            required(value, name);
        } else if (value != null) {
            throw invalid("Bu hareket türünde " + name + " alanı kullanılmaz. Alanı boş bırakın.");
        }
    }

    /** Ad planda ve plansız tahsilatta zorunludur: paranın kimden geldiği bilinmelidir. */
    private static void requireCustomerFields(LedgerEntryType type, LedgerEntryRequest request, boolean planned) {
        boolean unplannedCollection = type == LedgerEntryType.INSTALMENT_COLLECTION && !planned;
        if (type == LedgerEntryType.OPENING_INSTALMENT || request.method() == LedgerPaymentMethod.INSTALMENT
                || unplannedCollection) {
            required(blankToNull(request.customerName()), CUSTOMER_NAME);
        } else if (type != LedgerEntryType.SALE) {
            requireField(blankToNull(request.customerName()), false, CUSTOMER_NAME);
            requireField(blankToNull(request.customerPhone()), false, CUSTOMER_PHONE);
        }
    }

    /** Taksitler yalnızca plan girilirken gönderilir; peşinat da yalnızca taksitli satışta olur. */
    static void requirePlanFieldsOf(LedgerEntryType type, LedgerEntryRequest request) {
        boolean instalmentSale = type == LedgerEntryType.SALE && request.method() == LedgerPaymentMethod.INSTALMENT;
        if (type != LedgerEntryType.INSTALMENT_COLLECTION) {
            requireField(request.planId(), false, "Taksit planı");
        }
        requireField(request.instalments(), instalmentSale || type == LedgerEntryType.OPENING_INSTALMENT,
                "Taksitler");
        if (!instalmentSale) {
            requireField(request.downPayment(), false, "Peşinat");
        }
    }

    /** Düzeltmede plan değişmez; vadelerin kendi ucu vardır. */
    static void requireNoPlanFields(LedgerEntryRequest request) {
        if (request.instalments() != null || request.downPayment() != null) {
            throw invalid("Taksitler kaydın düzeltmesinde gönderilmez. \"Vadeleri değiştir\" ile düzeltin.");
        }
    }

    /** Virmanın ve devreden banka alacağının mağazası yoktur; ikisini de yalnızca yönetici girer. */
    static boolean hasStore(LedgerEntryType type) {
        return type != LedgerEntryType.OPENING_RECEIVABLE && type != LedgerEntryType.BANK_TRANSFER;
    }

    /** İsteğin kasası; hareket kasasızsa {@code null}. {@link #requireFieldsOf} önce çağrılmış olmalıdır. */
    CashRegister registerOf(LedgerEntryType type, LedgerEntryRequest request) {
        return LedgerEntry.usesRegister(type, request.method()) ? writableRegister(type, request.registerId())
                : null;
    }

    /** Kasasız hareketin mağazası; hareketin kasası varsa ya da mağazası yoksa {@code null}. */
    Branch branchOf(LedgerEntryType type, LedgerEntryRequest request) {
        if (!hasStore(type) || LedgerEntry.usesRegister(type, request.method())) {
            return null;
        }
        if (request.branchId() == null) {
            return writableRegister(type, request.registerId()).getBranch();
        }
        Branch branch = found(branchRepository.findById(request.branchId()));
        access.require(branch.getId(), LedgerLevel.RECORD);
        return branch;
    }

    /** Görünmeyen kasa, olmayan kasayla aynı cevabı verir. */
    CashRegister writableRegister(LedgerEntryType type, Long id) {
        CashRegister register = found(registerRepository.findById(id));
        access.require(register.getBranch().getId(),
                type == LedgerEntryType.OPENING_INSTALMENT ? LedgerLevel.MANAGE : LedgerLevel.RECORD);
        return register;
    }

    private LocalDate validDate(LocalDate requested, LedgerEntry entry) {
        LocalDate date = required(requested, "Tarih");
        LocalDate today = clock.today();
        if (date.isAfter(today)) {
            throw invalid("İleri tarihli kayıt girilemez. Bugünü ya da geçmiş bir günü seçin.");
        }
        if (registersOf(entry).stream().anyMatch(register -> date.isBefore(register.getOpeningDate()))) {
            throw invalid("Kasanın açılış tarihinden önceye kayıt girilemez. Daha yeni bir tarih seçin.");
        }
        if (date.isBefore(today) && !branchesOf(entry).stream().allMatch(this::isManaged)) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION,
                    "Geçmiş güne yalnızca yönetme yetkisi olan kişi kayıt girebilir.");
        }
        return date;
    }

    private boolean isManaged(Branch branch) {
        return access.levelFor(branch.getId())
                .filter(level -> level.covers(LedgerLevel.MANAGE))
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

    private static void requireActive(Branch branch, Branch current) {
        if (branch != null && !branch.isActive() && (current == null || !branch.getId().equals(current.getId()))) {
            throw invalid("Pasif mağazaya kayıt girilemez. Etkin bir mağaza seçin.");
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

    private static String validDescription(LedgerEntryType type, String raw) {
        String description = blankToNull(raw);
        if (DESCRIBED.contains(type)) {
            required(description, "Açıklama");
        }
        if (description != null && description.length() > MAX_TEXT_LENGTH) {
            throw invalid("Açıklama en fazla " + MAX_TEXT_LENGTH + " karakter olabilir. Kısaltın.");
        }
        return description;
    }

    private static BigDecimal validCommission(BigDecimal commission, BigDecimal amount) {
        if (commission == null) {
            return null;
        }
        if (commission.signum() < 0 || commission.compareTo(amount) >= 0 || !LedgerAmounts.isStorable(commission)) {
            throw invalid("Beklenen kesinti sıfırdan küçük olamaz, tutardan küçük ve en fazla iki ondalıklı "
                    + "olmalıdır. Kesintiyi düzeltin.");
        }
        return LedgerAmounts.scaled(commission);
    }

    private static String validCustomerText(String raw, int maxLength, String field) {
        String text = blankToNull(raw);
        if (text == null) {
            return null;
        }
        // Aradaki fazla boşluk, aynı müşteriyi öneride iki kez gösterirdi.
        String collapsed = text.replaceAll("\\s+", " ");
        if (collapsed.length() > maxLength) {
            throw invalid(field + " en fazla " + maxLength + " karakter olabilir. Kısaltın.");
        }
        return collapsed;
    }

    private static String blankToNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip();
    }
}
