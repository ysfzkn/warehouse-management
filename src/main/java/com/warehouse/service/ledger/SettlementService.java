package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.PendingBankDto;
import com.warehouse.dto.ledger.SettlementDto;
import com.warehouse.dto.ledger.SettlementRequest;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.CurrentUser;
import com.warehouse.util.TurkishText;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.requestIdTaken;
import static com.warehouse.service.ledger.LedgerChecks.required;
import static com.warehouse.service.ledger.LedgerChecks.validReason;

/**
 * Bankanın yatırdığı toplu ödemeyi, kapattığı kart satışlarına bağlar ve geri alır. Banka
 * kesintisi girilmez, artandan bulunur: satış toplamı − hesaba geçen − düşülen iade.
 *
 * <p>İki işlem de yalnızca hareket satırlarını kilitler, id sırasıyla. Kasa kilidi almaz; önce
 * kasayı sonra satışı kilitleyen düzeltme ve iptalle bu yüzden birbirini bekleyemez. Kilitten
 * önce okunan satıra güvenilmez: satışın mağazası, tutarı ve durumu kilitten sonra denetlenir.</p>
 *
 * <p>Önce görünürlük sorulur, sonra yetki, en son satışın durumu. Aksi hâlde hata kodu,
 * görünmeyen bir mağazanın kaydı hakkında bilgi verirdi.</p>
 */
@Service
public class SettlementService {

    private static final Sort OLDEST_FIRST = Sort.by("entryDate", "id");
    private static final String GROSS_CHANGED =
            "Seçtiğiniz satışların toplamı siz bakarken değişti. Yenileyip tekrar deneyin.";
    private static final String SETTLEMENT_CHANGED =
            "Bu banka ödemesi siz açtıktan sonra değişti. Yenileyip tekrar deneyin.";
    private static final String ALREADY_SETTLED =
            "Seçtiğiniz satışlardan en az biri başka bir banka ödemesine işlenmiş. Listeyi yenileyip tekrar seçin.";
    private static final String MANAGE_EVERY_BRANCH =
            "Banka ödemesi için, içindeki bütün satışların mağazalarında yönetme yetkiniz olmalı.";

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final LedgerEntryRepository entryRepository;
    private final LedgerHistoryService history;
    private final LedgerEntryMapper mapper;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    public SettlementService(LedgerAccess access, LedgerClock clock, LedgerEntryRepository entryRepository,
                             LedgerHistoryService history, LedgerEntryMapper mapper, EntityManager entityManager,
                             PlatformTransactionManager transactionManager) {
        this.access = access;
        this.clock = clock;
        this.entryRepository = entryRepository;
        this.history = history;
        this.mapper = mapper;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Parası beklenen bankalar. Pasife alınmış banka da, parası yatana kadar listede kalır. */
    @Transactional(readOnly = true)
    public List<PendingBankDto> pending() {
        List<LedgerEntry> waiting = entryRepository.findAll(
                access.visibleEntries().and(LedgerSpecifications.pendingInBank()), OLDEST_FIRST);
        Map<Long, List<LedgerEntryDto>> byBank = mapper.toDtos(waiting).stream()
                .collect(Collectors.groupingBy(LedgerEntryDto::bankId, TreeMap::new, Collectors.toList()));
        return byBank.entrySet().stream()
                .map(bank -> new PendingBankDto(bank.getKey(), bank.getValue().get(0).bankName(),
                        sum(bank.getValue().stream().map(LedgerEntryDto::amount)), bank.getValue(),
                        sum(bank.getValue().stream().map(SettlementService::expectedNet))))
                .toList();
    }

    @Transactional(readOnly = true)
    public SettlementDto detail(Long id) {
        LedgerEntry settlement = visibleSettlement(id);
        List<LedgerEntry> sales = linkedTo(id);
        return toDto(settlement, sales, settlement.getCancelledAt() == null && managesAll(sales));
    }

    /**
     * Aynı kişinin aynı {@code requestId} ile gönderdiği istek, içeriği farklı olsa da ilk işlenen
     * ödemeyi döndürür. {@link LedgerEntryService#create} gibi, başka bir işlemin içinden
     * çağrılmamalıdır.
     */
    public SettlementDto settle(SettlementRequest request) {
        UUID requestId = required(request.requestId(), "İstek kimliği");
        try {
            return transaction.execute(status -> replay(requestId).orElseGet(() -> insert(request)));
        } catch (DataIntegrityViolationException violation) {
            // Aynı kimlik aynı anda farklı satışlarla geldiyse kaybeden, kazananın ödemesini döndürür.
            return transaction.execute(status -> replay(requestId)).orElseThrow(() -> violation);
        }
    }

    /** Satışlar yeniden bankada bekler, kesinti giderden çıkar; ödeme satırı iptal edilmiş olarak kalır. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SettlementDto cancel(Long id, CancelRequest request) {
        String reason = validReason(request.reason());
        LedgerEntry settlement = visibleSettlement(id);
        List<LedgerEntry> sales = linkedTo(id);
        lock(Stream.concat(sales.stream(), Stream.of(settlement)));

        visibleSettlement(id);
        // Yetkiden önce: geri alınmış ödemenin yetki sorulacak satışı kalmamıştır.
        if (settlement.getCancelledAt() != null) {
            throw invalid("Bu banka ödemesi zaten geri alınmış. Sayfayı yenileyin.");
        }
        requireManagesAll(sales);
        if (!settlement.getVersion().equals(request.version())) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_STALE, SETTLEMENT_CHANGED);
        }

        SettlementSnapshot before = SettlementSnapshot.of(settlement, sales);
        sales.forEach(sale -> sale.setSettlement(null));
        settlement.setCancelledAt(clock.now());
        settlement.setCancelledBy(CurrentUser.usernameOrSystem());
        settlement.setCancelReason(reason);
        entryRepository.flush();
        history.record(LedgerHistoryService.ENTRY, id, LedgerHistoryService.CANCEL, reason, before, null);
        // Görünürlük yeniden sorulmaz: geri alınan ödemeyi artık yalnızca yönetici görür.
        return toDto(settlement, sales, false);
    }

    private Optional<SettlementDto> replay(UUID requestId) {
        return entryRepository.findByCreatedByAndRequestId(CurrentUser.usernameOrSystem(), requestId)
                .map(saved -> {
                    if (saved.getType() != LedgerEntryType.BANK_SETTLEMENT) {
                        throw requestIdTaken();
                    }
                    return detail(saved.getId());
                });
    }

    private SettlementDto insert(SettlementRequest request) {
        Set<Long> ids = distinctIds(request.entryIds());
        Long bankId = required(request.bankId(), "Banka");
        LocalDate date = required(request.date(), "Tarih");
        BigDecimal net = validAmount(request.netAmount(), "Hesaba geçen tutar");
        BigDecimal refund = validAmount(request.refundDeducted(), "Düşülen iade");
        BigDecimal expectedGross = required(request.expectedGross(), "Seçilen satışların toplamı");

        List<LedgerEntry> sales = visibleEntries(ids);
        lock(sales.stream());
        // Kilidi beklerken aynı istek kaydedilmiş olabilir.
        Optional<SettlementDto> saved = replay(request.requestId());
        if (saved.isPresent()) {
            return saved.get();
        }
        visibleEntries(ids);
        requireManagesAll(sales);
        requireWaiting(sales, bankId);
        requireValidDate(date, sales);
        BigDecimal gross = sum(sales.stream().map(LedgerEntry::getAmount));
        if (gross.compareTo(expectedGross) != 0) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_STALE, GROSS_CHANGED);
        }

        LedgerEntry settlement = new LedgerEntry();
        settlement.setType(LedgerEntryType.BANK_SETTLEMENT);
        settlement.setEntryDate(date);
        settlement.setAmount(net);
        settlement.setCommission(commission(gross, net, refund));
        settlement.setRefundDeducted(refund);
        settlement.setRequestId(request.requestId());
        settlement.setCreatedBy(CurrentUser.usernameOrSystem());
        settlement.setCreatedAt(clock.now());
        Bank bank = sales.get(0).getBank();
        settlement.setBank(bank);
        settlement.setDescription(bank.getName() + " ödemesi, " + sales.size() + " kayıt");
        settlement.setSearchText(TurkishText.normalizeForSearch(settlement.getDescription(),
                settlement.getCreatedBy()));
        entryRepository.saveAndFlush(settlement);
        sales.forEach(sale -> sale.setSettlement(settlement));
        entryRepository.flush();
        history.record(LedgerHistoryService.ENTRY, settlement.getId(), LedgerHistoryService.CREATE, null, null,
                LedgerEntrySnapshot.of(settlement));
        return toDto(settlement, sales, true);
    }

    /** Biri bile görünmüyorsa hepsi "bulunamadı" der; olmayan kayıtla aynı cevap. */
    private List<LedgerEntry> visibleEntries(Set<Long> ids) {
        List<LedgerEntry> entries = entryRepository.findAll(
                access.visibleEntries().and(LedgerSpecifications.withIds(ids)), OLDEST_FIRST);
        if (entries.size() != ids.size()) {
            throw new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return entries;
    }

    private LedgerEntry visibleSettlement(Long id) {
        return found(Optional.of(access.visibleEntry(id))
                .filter(entry -> entry.getType() == LedgerEntryType.BANK_SETTLEMENT));
    }

    private List<LedgerEntry> linkedTo(Long settlementId) {
        return entryRepository.findBySettlementIdOrderByEntryDateAscIdAsc(settlementId);
    }

    /** Satırları id sırasıyla kilitler ve yeniden okur. */
    private void lock(Stream<LedgerEntry> entries) {
        entries.sorted(Comparator.comparing(LedgerEntry::getId))
                .forEach(entry -> entityManager.refresh(entry, LockModeType.PESSIMISTIC_WRITE));
    }

    private void requireManagesAll(List<LedgerEntry> sales) {
        if (!managesAll(sales)) {
            throw new WarehouseManagementException(ErrorCode.UNAUTHORIZED_ACTION, MANAGE_EVERY_BRANCH);
        }
    }

    /**
     * Devreden alacağın mağazası yoktur; onu yalnızca yönetici yönetir. Satışı olmayan ödeme,
     * okunurken geri alınmıştır; kimse yönetmez.
     */
    private boolean managesAll(List<LedgerEntry> sales) {
        if (sales.isEmpty()) {
            return false;
        }
        if (access.isAdmin()) {
            return true;
        }
        Map<Long, LedgerLevel> levels = access.levels();
        return sales.stream().allMatch(sale -> sale.ownerBranch() != null
                && levels.get(sale.ownerBranch().getId()) == LedgerLevel.MANAGE);
    }

    private static void requireWaiting(List<LedgerEntry> sales, Long bankId) {
        if (!sales.stream().allMatch(SettlementService::isPaidThroughBank)) {
            throw invalid("Banka ödemesine yalnızca kartla satışlar, kartla tahsilatlar ve devreden banka alacakları girer. "
                    + "Diğerlerini seçimden çıkarın.");
        }
        // Bankanın etkin olup olmadığına bakılmaz: pasif bankadaki para da yatar.
        if (!sales.stream().allMatch(sale -> sale.getBank().getId().equals(bankId))) {
            throw invalid("Seçtiğiniz satışların hepsi ödemeyi yapan bankada olmalı. Farklı bankadakileri çıkarın.");
        }
        if (sales.stream().anyMatch(sale -> sale.getCancelledAt() != null)) {
            throw invalid("Seçtiğiniz satışlardan en az biri silinmiş. Listeyi yenileyip tekrar seçin.");
        }
        if (sales.stream().anyMatch(sale -> sale.getSettlement() != null)) {
            throw new WarehouseManagementException(ErrorCode.LEDGER_ALREADY_SETTLED, ALREADY_SETTLED);
        }
    }

    private static boolean isPaidThroughBank(LedgerEntry entry) {
        return switch (entry.getType()) {
            case OPENING_RECEIVABLE -> true;
            case SALE, INSTALMENT_COLLECTION -> entry.getMethod() == LedgerPaymentMethod.CARD;
            default -> false;
        };
    }

    private static BigDecimal expectedNet(LedgerEntryDto entry) {
        return entry.expectedCommission() == null ? entry.amount()
                : entry.amount().subtract(entry.expectedCommission());
    }

    private void requireValidDate(LocalDate date, List<LedgerEntry> sales) {
        if (date.isAfter(clock.today())) {
            throw invalid("Yattığı gün ileri bir tarih olamaz. Bugünü ya da geçmiş bir günü seçin.");
        }
        if (sales.stream().anyMatch(sale -> date.isBefore(sale.getEntryDate()))) {
            throw invalid("Yattığı gün, seçilen en yeni satıştan önce olamaz. Tarihi ya da seçimi düzeltin.");
        }
    }

    private static BigDecimal commission(BigDecimal gross, BigDecimal net, BigDecimal refund) {
        BigDecimal commission = gross.subtract(net).subtract(refund);
        if (commission.signum() < 0) {
            throw invalid("Hesaba geçen ile düşülen iadenin toplamı seçilen satışları aşıyor. Eksik satış varsa "
                    + "ekleyin ya da iadenin kalanını sonraki ödemeye yazın.");
        }
        return commission;
    }

    private static Set<Long> distinctIds(List<Long> entryIds) {
        required(entryIds, "Satışlar").forEach(id -> required(id, "Satış"));
        if (entryIds.isEmpty()) {
            throw invalid("En az bir satış seçin.");
        }
        Set<Long> ids = new HashSet<>(entryIds);
        if (ids.size() != entryIds.size()) {
            throw invalid("Aynı satış bir ödemede iki kez seçilemez. Listeyi yenileyip tekrar seçin.");
        }
        return ids;
    }

    /** Hesaba geçen ve düşülen iade sıfır olabilir. */
    private static BigDecimal validAmount(BigDecimal amount, String field) {
        required(amount, field);
        if (amount.signum() < 0 || !LedgerAmounts.isStorable(amount)) {
            throw invalid(field + " eksi olamaz ve en fazla iki ondalıklı olabilir. Tutarı düzeltin.");
        }
        return amount.setScale(LedgerAmounts.DECIMALS);
    }

    private SettlementDto toDto(LedgerEntry settlement, List<LedgerEntry> sales, boolean cancellable) {
        BigDecimal gross = sum(Stream.of(settlement.getAmount(), settlement.getCommission(),
                settlement.getRefundDeducted()));
        return new SettlementDto(mapper.toDto(settlement), gross, mapper.toDtos(sales), cancellable);
    }

    private static BigDecimal sum(Stream<BigDecimal> amounts) {
        return amounts.reduce(BigDecimal.ZERO, BigDecimal::add).setScale(LedgerAmounts.DECIMALS);
    }
}
