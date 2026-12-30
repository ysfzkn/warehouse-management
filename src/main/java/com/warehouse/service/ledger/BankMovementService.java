package com.warehouse.service.ledger;

import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.BankMovementDto;
import com.warehouse.dto.ledger.BankMovementDto.Direction;
import com.warehouse.dto.ledger.BankMovementDto.TotalsDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.PageLimits;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import static com.warehouse.service.ledger.LedgerChecks.found;

/**
 * Bir hesabın hareketleri ve kayıtlara göre bakiyesi. Satırlar ve dönem toplamları kişinin
 * gördükleridir; bakiye bütün hareketlerden hesaplandığı için yalnızca yöneticiye verilir.
 * Cevabın bütün sorguları aynı anı okur (bkz. {@link LedgerQueryService}).
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class BankMovementService {

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final BankRepository bankRepository;
    private final LedgerEntryRepository entryRepository;
    private final LedgerEntryMapper mapper;

    public BankMovementService(LedgerAccess access, LedgerClock clock, BankRepository bankRepository,
                               LedgerEntryRepository entryRepository, LedgerEntryMapper mapper) {
        this.access = access;
        this.clock = clock;
        this.bankRepository = bankRepository;
        this.entryRepository = entryRepository;
        this.mapper = mapper;
    }

    /** Yeniden eskiye. Giren ve çıkan toplamı sayfanın değil, dönemin tamamıdır. */
    public PagedResponse<BankMovementDto> movements(Long bankId, LocalDate from, LocalDate to,
                                                    Integer page, Integer size) {
        // Günlük yetkisi olmayan kişi bankanın var olduğunu da öğrenemez.
        if (!access.hasAnyAccess()) {
            throw new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        Bank bank = found(bankRepository.findById(bankId));
        LedgerChecks.requireOrdered(from, to);
        Specification<LedgerEntry> visible = access.visibleEntries().and(inPeriod(from, to));
        Specification<LedgerEntry> in = LedgerSpecifications.intoAccount(bankId);
        Specification<LedgerEntry> out = LedgerSpecifications.outOfAccount(bankId);
        Page<LedgerEntry> rows = entryRepository.findAll(visible.and(in.or(out)),
                PageRequest.of(PageLimits.page(page), PageLimits.size(size), LedgerQueryService.NEWEST_FIRST));
        boolean admin = access.isAdmin();
        TotalsDto totals = new TotalsDto(sum(visible.and(in)), sum(visible.and(out)),
                admin ? balance(bank) : null, admin ? bank.getOpeningDate() : null);
        return new PagedResponse<>(
                mapper.toDtos(rows.getContent()).stream()
                        .map(row -> new BankMovementDto(row, directionOf(row, bankId))).toList(),
                rows.getNumber(), rows.getSize(), rows.getTotalElements(), rows.getTotalPages(),
                rows.isFirst(), rows.isLast(), Map.of(LedgerQueryService.TOTALS, totals));
    }

    /** Başlangıç gününün hareketleri de sayılır. */
    private BigDecimal balance(Bank bank) {
        if (bank.getOpeningBalance() == null) {
            return null;
        }
        Specification<LedgerEntry> since = inPeriod(bank.getOpeningDate(), clock.today());
        return LedgerAmounts.scaled(bank.getOpeningBalance()
                .add(sum(since.and(LedgerSpecifications.intoAccount(bank.getId()))))
                .subtract(sum(since.and(LedgerSpecifications.outOfAccount(bank.getId())))));
    }

    private BigDecimal sum(Specification<LedgerEntry> entries) {
        return LedgerAmounts.scaled(entryRepository.sumAmount(entries));
    }

    private static Specification<LedgerEntry> inPeriod(LocalDate from, LocalDate to) {
        return LedgerSpecifications.matching(LedgerFilter.period(from, to, null), Set.of());
    }

    /** Satır hesabın hareketidir; yalnızca virmanın yönü bankaya göre değişir. */
    private static Direction directionOf(LedgerEntryDto row, Long bankId) {
        boolean out = switch (row.type()) {
            case BANK_TRANSFER -> bankId.equals(row.bankId());
            case BANK_OUT, EXPENSE -> true;
            default -> false;
        };
        return out ? Direction.OUT : Direction.IN;
    }
}
