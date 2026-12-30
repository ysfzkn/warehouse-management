package com.warehouse.service.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.DayViewDto.ChecksDto;
import com.warehouse.dto.ledger.ExpenseSummaryDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.dto.ledger.LedgerTotalsDto;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.LedgerEntryAggregates.TypeSum;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.PageLimits;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.requireOrdered;
import static com.warehouse.service.ledger.LedgerChecks.required;

/**
 * Gün görünümü, hareket listesi ve toplamlar. Her sorgu {@link LedgerAccess#visibleEntries} ile
 * başlar; görünmeyen mağaza ya da kasayla süzmek "bulunamadı" der, yoksa boş liste ile dolu
 * liste arasındaki fark o mağaza hakkında bilgi verirdi.
 *
 * <p>Bir cevap birkaç sorgudan oluşur. Hepsi verinin aynı anını okur (REPEATABLE_READ); yoksa araya
 * giren kayıt toplamda görünür, satırlarda görünmezdi. Açık bir işlemin içinden çağrılırsa o işlemin
 * yalıtımı geçerli kalır; bu yüzden yalnızca uçlardan çağrılır.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class LedgerQueryService {

    /** {@link PagedResponse#getMetadata} içinde toplamların adı. */
    static final String TOTALS = "totals";
    private static final String COMMISSION_NAME = "Banka kesintisi";
    /** Aynı günde çok kayıt olur; id olmadan sıra sayfadan sayfaya değişebilirdi. */
    static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "entryDate", "id");
    /** Satış, gider ya da tahsilat olmayanlar. Devreden alacak ve taksit bir gün hareketi değildir. */
    private static final Set<LedgerEntryType> TRANSFERS = EnumSet.of(
            LedgerEntryType.BANK_SETTLEMENT, LedgerEntryType.BANK_DEPOSIT, LedgerEntryType.CASH_IN,
            LedgerEntryType.CASH_OUT, LedgerEntryType.REGISTER_TRANSFER, LedgerEntryType.COUNT_SURPLUS,
            LedgerEntryType.COUNT_SHORTAGE, LedgerEntryType.BANK_TRANSFER, LedgerEntryType.BANK_IN,
            LedgerEntryType.BANK_OUT);

    private final LedgerAccess access;
    private final LedgerEntryRepository entryRepository;
    private final BranchRepository branchRepository;
    private final CashRegisterRepository registerRepository;
    private final LedgerEntryMapper mapper;
    private final RegisterDayReader registerDays;
    private final InstalmentQueryService instalments;

    public LedgerQueryService(LedgerAccess access, LedgerEntryRepository entryRepository,
                              BranchRepository branchRepository, CashRegisterRepository registerRepository,
                              LedgerEntryMapper mapper, RegisterDayReader registerDays,
                              InstalmentQueryService instalments) {
        this.access = access;
        this.entryRepository = entryRepository;
        this.branchRepository = branchRepository;
        this.registerRepository = registerRepository;
        this.mapper = mapper;
        this.registerDays = registerDays;
        this.instalments = instalments;
    }

    /** {@code branchId} boşsa kişinin gördüğü bütün mağazalar. */
    public DayViewDto day(LocalDate date, Long branchId) {
        required(date, "Tarih");
        Specification<LedgerEntry> entries = visibleMatching(LedgerFilter.period(date, date, branchId));
        List<LedgerEntryDto> rows = mapper.toDtos(entryRepository.findAll(entries, NEWEST_FIRST));
        Set<Long> branchIds = branchId == null ? access.visibleBranchIds() : Set.of(branchId);
        List<LedgerEntryDto> income = ofType(rows, LedgerEntryType.SALE::equals);
        List<LedgerEntryDto> expenses = ofType(rows, LedgerEntryType.EXPENSE::equals);
        List<LedgerEntryDto> transfers = ofType(rows, TRANSFERS::contains);
        List<LedgerEntryDto> collections = ofType(rows, LedgerEntryType.INSTALMENT_COLLECTION::equals);
        return new DayViewDto(date, totals(entries), income, expenses, transfers,
                registerDays.read(branchIds, date), collections,
                checks(List.of(income, expenses, transfers, collections)), instalments.due(branchIds));
    }

    /** Günde gösterilmeyen satır sayılmaz; yoksa "hepsini işaretle" hiç bitmezdi. */
    private static ChecksDto checks(List<List<LedgerEntryDto>> shown) {
        List<LedgerEntryDto> rows = shown.stream().flatMap(List::stream).toList();
        return new ChecksDto(rows.size(), (int) rows.stream().filter(row -> row.checkedAt() != null).count());
    }

    /** Yeniden eskiye. Toplamlar sayfanın değil, süzgece uyan bütün hareketlerindir. */
    public PagedResponse<LedgerEntryDto> entries(LedgerFilter filter, Integer page, Integer size) {
        Specification<LedgerEntry> entries = visibleMatching(filter);
        Page<LedgerEntry> found = entryRepository.findAll(entries,
                PageRequest.of(PageLimits.page(page), PageLimits.size(size), NEWEST_FIRST));
        return new PagedResponse<>(mapper.toDtos(found.getContent()), found.getNumber(), found.getSize(),
                found.getTotalElements(), found.getTotalPages(), found.isFirst(), found.isLast(),
                Map.of(TOTALS, totals(entries)));
    }

    /** Toplam satırlardan bulunur: iki sorgu arasında kaydedilen gider ikisini ayrı düşüremez. */
    public ExpenseSummaryDto expenseSummary(LocalDate from, LocalDate to, Long branchId) {
        Specification<LedgerEntry> entries = visibleMatching(LedgerFilter.period(from, to, branchId));
        BigDecimal commissionTotal = totals(entries).commission();
        Stream<ExpenseSummaryDto.Line> categories = entryRepository.sumByCategory(counted(entries)).stream()
                .map(sum -> new ExpenseSummaryDto.Line(sum.categoryId(), sum.name(), scaled(sum.amount())));
        Stream<ExpenseSummaryDto.Line> commission = commissionTotal.signum() == 0 ? Stream.empty()
                : Stream.of(new ExpenseSummaryDto.Line(null, COMMISSION_NAME, commissionTotal));
        List<ExpenseSummaryDto.Line> lines = Stream.concat(categories, commission)
                .sorted(Comparator.comparing(ExpenseSummaryDto.Line::amount).reversed()
                        .thenComparing(ExpenseSummaryDto.Line::name))
                .toList();
        BigDecimal total = lines.stream().map(ExpenseSummaryDto.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new ExpenseSummaryDto(scaled(total), lines);
    }

    /** "Giren kişi" süzgecinin seçenekleri: görünen kayıtları girenler, iptal edilenler dahil. */
    public List<String> creators() {
        return entryRepository.findCreators(access.visibleEntries());
    }

    private Specification<LedgerEntry> visibleMatching(LedgerFilter filter) {
        requireOrdered(filter.from(), filter.to());
        if (filter.branchId() != null) {
            // Yönetici için yetki sorusu olmayan mağazada da geçer; önce kayıt aranır.
            requireVisible(found(branchRepository.findById(filter.branchId())).getId());
        }
        if (filter.registerId() != null) {
            requireVisible(found(registerRepository.findById(filter.registerId())).getBranch().getId());
        }
        return access.visibleEntries().and(LedgerSpecifications.matching(filter, access.visibleBranchIds()));
    }

    private void requireVisible(Long branchId) {
        access.require(branchId, LedgerLevel.VIEW);
    }

    /** İptaller listede istenmiş olsa bile toplama girmez. */
    private static Specification<LedgerEntry> counted(Specification<LedgerEntry> entries) {
        return entries.and(LedgerSpecifications.notCancelled());
    }

    /**
     * Bankadan yatan para satışta zaten sayılmıştır, satışa eklenmez; ödemeden yalnızca kesinti
     * gidere girer. Taksitli satış satış gününde sayılır, tahsilatları satışa eklenmez. Yatırma, aktarım, para koyma ve alma, kasa farkı ve devreden alacak ne satış
     * ne giderdir.
     */
    private LedgerTotalsDto totals(Specification<LedgerEntry> entries) {
        List<TypeSum> sums = entryRepository.sumByTypeAndMethod(counted(entries));
        Predicate<TypeSum> sale = sum -> sum.type() == LedgerEntryType.SALE;
        Predicate<TypeSum> settlement = sum -> sum.type() == LedgerEntryType.BANK_SETTLEMENT;
        Predicate<TypeSum> collection = sum -> sum.type() == LedgerEntryType.INSTALMENT_COLLECTION;
        BigDecimal sales = total(sums, sale, TypeSum::amount);
        BigDecimal commission = total(sums, settlement, TypeSum::commission);
        BigDecimal expenses = total(sums, sum -> sum.type() == LedgerEntryType.EXPENSE, TypeSum::amount)
                .add(commission);
        return new LedgerTotalsDto(sales,
                total(sums, sale.and(paidBy(LedgerPaymentMethod.CASH)), TypeSum::amount),
                total(sums, sale.and(paidBy(LedgerPaymentMethod.CARD)), TypeSum::amount),
                total(sums, sale.and(paidBy(LedgerPaymentMethod.TRANSFER)), TypeSum::amount),
                expenses, commission, sales.subtract(expenses), total(sums, settlement, TypeSum::amount),
                total(sums, sale.and(paidBy(LedgerPaymentMethod.INSTALMENT)), TypeSum::amount),
                total(sums, collection, TypeSum::amount),
                total(sums, collection.and(paidBy(LedgerPaymentMethod.CASH)), TypeSum::amount),
                total(sums, collection.and(paidBy(LedgerPaymentMethod.CARD)), TypeSum::amount),
                total(sums, collection.and(paidBy(LedgerPaymentMethod.TRANSFER)), TypeSum::amount));
    }

    private static Predicate<TypeSum> paidBy(LedgerPaymentMethod method) {
        return sum -> sum.method() == method;
    }

    private static BigDecimal total(List<TypeSum> sums, Predicate<TypeSum> which,
                                    Function<TypeSum, BigDecimal> amount) {
        return scaled(sums.stream().filter(which).map(amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static BigDecimal scaled(BigDecimal amount) {
        return amount.setScale(LedgerAmounts.DECIMALS);
    }

    private static List<LedgerEntryDto> ofType(List<LedgerEntryDto> rows, Predicate<LedgerEntryType> type) {
        return rows.stream().filter(row -> type.test(row.type())).toList();
    }
}
