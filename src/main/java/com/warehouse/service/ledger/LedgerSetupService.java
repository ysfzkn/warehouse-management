package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.BranchDto;
import com.warehouse.dto.ledger.GrantDto;
import com.warehouse.dto.ledger.GrantRequest;
import com.warehouse.dto.ledger.LedgerMeDto;
import com.warehouse.dto.ledger.LedgerSetupDto;
import com.warehouse.dto.ledger.NamedItemDto;
import com.warehouse.dto.ledger.NamedItemRequest;
import com.warehouse.dto.ledger.RegisterDto;
import com.warehouse.dto.ledger.RegisterRequest;
import com.warehouse.entity.User;
import com.warehouse.entity.UserRole;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.UserRepository;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.BranchGrantRepository;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import com.warehouse.repository.ledger.ExpenseCategoryRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.util.Locales;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Günlük'ün tanımları: mağaza, kasa, banka, gider türü ve kişi yetkileri. Hiçbiri silinmez,
 * pasife alınır. Test veritabanında V119'un kısıtları olmadığı için kurallar burada denetlenir.
 */
@Service
@Transactional(readOnly = true)
public class LedgerSetupService {

    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_DECIMALS = 2;
    /** NUMERIC(14,2) sütununa sığmayan ilk tutar. */
    private static final BigDecimal AMOUNT_LIMIT = BigDecimal.TEN.pow(12);
    private static final Sort BY_ID = Sort.by("id");

    private final LedgerAccess access;
    private final LedgerHistoryService history;
    private final LedgerClock clock;
    private final CashBalanceService cashBalance;
    private final BranchRepository branchRepository;
    private final CashRegisterRepository registerRepository;
    private final BankRepository bankRepository;
    private final ExpenseCategoryRepository categoryRepository;
    private final BranchGrantRepository grantRepository;
    private final DayClosingRepository closingRepository;
    private final LedgerEntryRepository entryRepository;
    private final UserRepository userRepository;

    public LedgerSetupService(LedgerAccess access, LedgerHistoryService history, LedgerClock clock,
                              CashBalanceService cashBalance,
                              BranchRepository branchRepository, CashRegisterRepository registerRepository,
                              BankRepository bankRepository, ExpenseCategoryRepository categoryRepository,
                              BranchGrantRepository grantRepository, DayClosingRepository closingRepository,
                              LedgerEntryRepository entryRepository, UserRepository userRepository) {
        this.access = access;
        this.history = history;
        this.clock = clock;
        this.cashBalance = cashBalance;
        this.branchRepository = branchRepository;
        this.registerRepository = registerRepository;
        this.bankRepository = bankRepository;
        this.categoryRepository = categoryRepository;
        this.grantRepository = grantRepository;
        this.closingRepository = closingRepository;
        this.entryRepository = entryRepository;
        this.userRepository = userRepository;
    }

    public LedgerMeDto me() {
        return new LedgerMeDto(access.isAdmin(), access.hasAnyAccess(), access.levels());
    }

    /** Günlük yetkisi olmayan kişiye banka ve gider türü adları da verilmez. */
    public LedgerSetupDto setup() {
        if (!access.hasAnyAccess()) {
            return new LedgerSetupDto(List.of(), List.of(), List.of());
        }
        Map<Long, LedgerLevel> levels = access.levels();
        Set<Long> closed = closingRepository.findClosedRegisterIds();
        Map<Long, List<RegisterDto>> registers = registerRepository.findAll(BY_ID).stream()
                .filter(register -> levels.containsKey(register.getBranch().getId()))
                .map(register -> toDto(register, closed.contains(register.getId())))
                .collect(Collectors.groupingBy(RegisterDto::branchId));
        List<BranchDto> branches = branchRepository.findAll(BY_ID).stream()
                .filter(branch -> levels.containsKey(branch.getId()))
                .map(branch -> toDto(branch, levels.get(branch.getId()),
                        registers.getOrDefault(branch.getId(), List.of())))
                .toList();
        return new LedgerSetupDto(branches, banks().toList(), categories().toList());
    }

    @Transactional
    public BranchDto createBranch(NamedItemRequest request) {
        access.requireAdmin();
        return save(new Branch(), request);
    }

    @Transactional
    public BranchDto updateBranch(Long id, NamedItemRequest request) {
        requireAdminFor(id);
        return save(found(branchRepository.findById(id)), request);
    }

    @Transactional
    public NamedItemDto createBank(NamedItemRequest request) {
        access.requireAdmin();
        return save(new Bank(), request);
    }

    @Transactional
    public NamedItemDto updateBank(Long id, NamedItemRequest request) {
        access.requireAdmin();
        return save(found(bankRepository.findById(id)), request);
    }

    @Transactional
    public NamedItemDto createCategory(NamedItemRequest request) {
        access.requireAdmin();
        return save(new ExpenseCategory(), request);
    }

    @Transactional
    public NamedItemDto updateCategory(Long id, NamedItemRequest request) {
        access.requireAdmin();
        return save(found(categoryRepository.findById(id)), request);
    }

    /** Mağazayı yöneten kişi de kasa ekler. */
    @Transactional
    public RegisterDto createRegister(RegisterRequest request) {
        Branch branch = found(branchRepository.findById(required(request.branchId(), "Mağaza")));
        access.require(branch.getId(), LedgerLevel.MANAGE);
        if (!branch.isActive()) {
            throw invalid("Pasif mağazaya kasa eklenemez. Önce mağazayı etkinleştirin.");
        }

        CashRegister register = new CashRegister();
        register.setBranch(branch);
        assign(register, validated(register, request));
        registerRepository.saveAndFlush(register);
        requireEmptyIfDeactivated(register, true);
        history.record(LedgerHistoryService.REGISTER, register.getId(), LedgerHistoryService.CREATE, null,
                null, snapshot(register));
        return toDto(register, false);
    }

    /** Yalnızca yönetici. İlk kapanıştan sonra açılış nakdi ve tarihi sabittir. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RegisterDto updateRegister(Long id, RegisterRequest request) {
        CashRegister register = found(registerRepository.findById(id));
        requireAdminFor(register.getBranch().getId());
        // Nakde bakan denetimler, aynı anda girilen bir hareketi görmeden yapılmamalı.
        cashBalance.lock(id);
        if (!register.getVersion().equals(request.version())) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_STALE);
        }
        boolean closed = closingRepository.existsByRegisterId(id);
        RegisterSnapshot before = snapshot(register);
        RegisterSnapshot after = validated(register, request);
        requireOpeningChangeAllowed(id, closed, before, after);

        assign(register, after);
        registerRepository.saveAndFlush(register);
        requireEmptyIfDeactivated(register, before.active());
        if (openingChanged(before, after)) {
            cashBalance.assertNeverNegative(id, after.openingDate());
        }
        if (!before.equals(after)) {
            history.record(LedgerHistoryService.REGISTER, id, LedgerHistoryService.UPDATE, null, before, after);
        }
        return toDto(register, closed);
    }

    /** Yetki tablosu: yönetici olmayan herkes, yetkisi olsun olmasın. */
    public List<GrantDto> grants() {
        access.requireAdmin();
        Map<Long, List<BranchGrant>> byUser = grantRepository.findAll().stream()
                .collect(Collectors.groupingBy(BranchGrant::getUserId));
        return userRepository.findAll().stream()
                .filter(user -> user.getRole() != UserRole.ADMIN)
                .sorted(Comparator.comparing(User::getUsername))
                .map(user -> toDto(user, byUser.getOrDefault(user.getId(), List.of())))
                .toList();
    }

    @Transactional
    public GrantDto saveGrant(GrantRequest request) {
        access.requireAdmin();
        User user = found(userRepository.findById(required(request.userId(), "Kişi")));
        Branch branch = found(branchRepository.findById(required(request.branchId(), "Mağaza")));
        if (user.getRole() == UserRole.ADMIN) {
            throw invalid("Yönetici her mağazada yetkilidir; ayrıca yetki verilmez.");
        }
        BranchGrant grant = grantRepository.findByUserIdAndBranchId(user.getId(), branch.getId()).orElse(null);
        LedgerLevel previous = grant == null ? null : grant.getLevel();
        if (previous != request.level()) {
            changeGrant(grant, user, branch, request.level());
            String action = previous == null ? LedgerHistoryService.CREATE
                    : request.level() == null ? LedgerHistoryService.REMOVE : LedgerHistoryService.UPDATE;
            history.record(LedgerHistoryService.GRANT, user.getId(), action, null,
                    snapshot(user, branch, previous), snapshot(user, branch, request.level()));
        }
        return toDto(user, grantRepository.findByUserId(user.getId()));
    }

    private void changeGrant(BranchGrant existing, User user, Branch branch, LedgerLevel level) {
        if (level == null) {
            grantRepository.delete(existing);
            return;
        }
        BranchGrant grant = existing == null ? new BranchGrant() : existing;
        grant.setUserId(user.getId());
        grant.setBranch(branch);
        grant.setLevel(level);
        grantRepository.save(grant);
    }

    /** Görünmeyen mağaza "bulunamadı", görünen mağazada yönetici olmayan "yetkiniz yok" alır. */
    private void requireAdminFor(Long branchId) {
        access.require(branchId, LedgerLevel.VIEW);
        access.requireAdmin();
    }

    private BranchDto save(Branch branch, NamedItemRequest request) {
        branch.setName(uniqueName(request.name(), branch.getId(), branchRepository.findAll().stream()
                .map(other -> new NamedItemDto(other.getId(), other.getName(), other.isActive()))));
        branch.setActive(activeOr(request.active(), branch.isActive()));
        branchRepository.save(branch);
        Set<Long> closed = closingRepository.findClosedRegisterIds();
        List<RegisterDto> registers = registerRepository.findByBranchIdOrderById(branch.getId()).stream()
                .map(register -> toDto(register, closed.contains(register.getId())))
                .toList();
        return toDto(branch, LedgerLevel.MANAGE, registers);
    }

    private NamedItemDto save(Bank bank, NamedItemRequest request) {
        bank.setName(uniqueName(request.name(), bank.getId(), banks()));
        bank.setActive(activeOr(request.active(), bank.isActive()));
        return toDto(bankRepository.save(bank));
    }

    private NamedItemDto save(ExpenseCategory category, NamedItemRequest request) {
        category.setName(uniqueName(request.name(), category.getId(), categories()));
        category.setActive(activeOr(request.active(), category.isActive()));
        return toDto(categoryRepository.save(category));
    }

    /** İsteğin kasaya uygulanmış hâli; bütün denetimler geçmeden entity'ye dokunulmaz. */
    private RegisterSnapshot validated(CashRegister register, RegisterRequest request) {
        String name = uniqueName(request.name(), register.getId(),
                registerRepository.findByBranchIdOrderById(register.getBranch().getId()).stream()
                        .map(other -> new NamedItemDto(other.getId(), other.getName(), other.isActive())));
        return new RegisterSnapshot(name, openingCash(request.openingCash()),
                openingDate(request.openingDate()), activeOr(request.active(), register.isActive()));
    }

    /** Yazıldıktan sonra bakılır ki aynı istekle değişen açılış nakdi de hesaba girsin. */
    private void requireEmptyIfDeactivated(CashRegister register, boolean wasActive) {
        if (wasActive && !register.isActive()
                && cashBalance.balance(register.getId(), clock.today()).signum() != 0) {
            throw invalid("İçinde nakit olan kasa pasife alınamaz. Önce nakdi bankaya yatırın ya da alın.");
        }
    }

    private static boolean openingChanged(RegisterSnapshot before, RegisterSnapshot after) {
        return !before.openingCash().equals(after.openingCash())
                || !before.openingDate().equals(after.openingDate());
    }

    private static void assign(CashRegister register, RegisterSnapshot values) {
        register.setName(values.name());
        register.setOpeningCash(values.openingCash());
        register.setOpeningDate(values.openingDate());
        register.setActive(values.active());
    }

    private void requireOpeningChangeAllowed(Long registerId, boolean closed,
                                             RegisterSnapshot before, RegisterSnapshot after) {
        boolean dateChanged = !before.openingDate().equals(after.openingDate());
        if (closed && openingChanged(before, after)) {
            throw invalid("Kasada gün kapatıldıktan sonra açılış nakdi ve tarihi değiştirilemez.");
        }
        if (dateChanged && entryRepository.findFirstDateOfRegister(registerId)
                .filter(after.openingDate()::isAfter).isPresent()) {
            throw invalid("Açılış tarihi kasadaki ilk hareketten sonraya alınamaz.");
        }
    }

    /**
     * Ad kırpılır; Türkçe büyük/küçük harf kuralıyla aynı olan iki ad mükerrer sayılır
     * ("IŞIK" ile "ışık" aynıdır).
     */
    private static String uniqueName(String raw, Long selfId, Stream<NamedItemDto> existing) {
        String name = required(raw, "Ad").strip();
        if (name.isEmpty()) {
            throw new WarehouseManagementException(ErrorCode.REQUIRED_FIELD_MISSING, "Ad");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw invalid("Ad en fazla " + MAX_NAME_LENGTH + " karakter olabilir.");
        }
        String key = name.toLowerCase(Locales.TR);
        if (existing.anyMatch(other -> !other.id().equals(selfId)
                && other.name().strip().toLowerCase(Locales.TR).equals(key))) {
            throw new WarehouseManagementException(ErrorCode.DUPLICATE_KEY, "Bu ad zaten kullanılıyor: " + name);
        }
        return name;
    }

    private static BigDecimal openingCash(BigDecimal amount) {
        required(amount, "Açılış nakdi");
        if (amount.signum() < 0 || amount.compareTo(AMOUNT_LIMIT) >= 0
                || amount.stripTrailingZeros().scale() > MAX_DECIMALS) {
            throw invalid("Açılış nakdi eksi olamaz ve en fazla iki ondalıklı olabilir.");
        }
        return amount.setScale(MAX_DECIMALS);
    }

    private LocalDate openingDate(LocalDate date) {
        if (required(date, "Açılış tarihi").isAfter(clock.today())) {
            throw invalid("Açılış tarihi ileri bir tarih olamaz.");
        }
        return date;
    }

    private static boolean activeOr(Boolean requested, boolean current) {
        return requested == null ? current : requested;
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

    private Stream<NamedItemDto> banks() {
        return bankRepository.findAll(BY_ID).stream().map(LedgerSetupService::toDto);
    }

    private Stream<NamedItemDto> categories() {
        return categoryRepository.findAll(BY_ID).stream().map(LedgerSetupService::toDto);
    }

    private static NamedItemDto toDto(Bank bank) {
        return new NamedItemDto(bank.getId(), bank.getName(), bank.isActive());
    }

    private static NamedItemDto toDto(ExpenseCategory category) {
        return new NamedItemDto(category.getId(), category.getName(), category.isActive());
    }

    private static BranchDto toDto(Branch branch, LedgerLevel level, List<RegisterDto> registers) {
        return new BranchDto(branch.getId(), branch.getName(), branch.isActive(), level, registers);
    }

    private RegisterDto toDto(CashRegister register, boolean closed) {
        return new RegisterDto(register.getId(), register.getBranch().getId(), register.getName(),
                register.getOpeningCash(), register.getOpeningDate(), register.isActive(),
                access.isAdmin() && !closed, register.getVersion());
    }

    private static GrantDto toDto(User user, List<BranchGrant> grants) {
        return new GrantDto(user.getId(), user.getUsername(), grants.stream()
                .collect(Collectors.toUnmodifiableMap(grant -> grant.getBranch().getId(), BranchGrant::getLevel)));
    }

    private static RegisterSnapshot snapshot(CashRegister register) {
        return new RegisterSnapshot(register.getName(), register.getOpeningCash().setScale(MAX_DECIMALS),
                register.getOpeningDate(), register.isActive());
    }

    /** Erişim yokken geçmişte "önce" ya da "sonra" boş kalır. */
    private static GrantSnapshot snapshot(User user, Branch branch, LedgerLevel level) {
        return level == null ? null
                : new GrantSnapshot(user.getUsername(), branch.getId(), branch.getName(), level);
    }

    private record RegisterSnapshot(String name, BigDecimal openingCash, LocalDate openingDate, boolean active) {
    }

    private record GrantSnapshot(String username, Long branchId, String branchName, LedgerLevel level) {
    }
}
