package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.entity.ledger.LedgerEntry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Hareketi isteyen kişiye göre ekrana giden hâle çevirir: düzeltebilir mi ve görmediği mağazanın
 * adı gizlenmiş hâliyle. Lazy alanlar okunduğu için bir işlemin içinden çağrılır.
 */
@Component
public class LedgerEntryMapper {

    private final LedgerEntryLocks locks;

    public LedgerEntryMapper(LedgerEntryLocks locks) {
        this.locks = locks;
    }

    public LedgerEntryDto toDto(LedgerEntry entry) {
        return toDto(entry, locks.factsFor(List.of(entry)));
    }

    /** Sırayı korur; yetki ve kilit bilgisi satır başına değil bir kez okunur. */
    public List<LedgerEntryDto> toDtos(List<LedgerEntry> entries) {
        LedgerEntryLocks.Facts facts = locks.factsFor(entries);
        return entries.stream().map(entry -> toDto(entry, facts)).toList();
    }

    private LedgerEntryDto toDto(LedgerEntry entry, LedgerEntryLocks.Facts facts) {
        CashRegister register = entry.usesRegister() ? entry.getRegister() : null;
        Branch branch = entry.ownerBranch();
        CashRegister counter = entry.getCounterRegister();
        Bank bank = entry.getBank();
        Bank counterBank = entry.getCounterBank();
        // Tahsilatın müşterisi planındadır; görünmeyen planınki verilmez.
        LedgerEntry customerOf = entry.getPlan() == null ? entry
                : LedgerEntryLocks.seesPlanOf(entry, facts) ? entry.getPlan() : null;
        ExpenseCategory category = entry.getCategory();
        LedgerEntry settlement = entry.getSettlement();
        boolean hidden = branch != null && !facts.levels().containsKey(branch.getId());
        boolean counterHidden = counter != null && !facts.levels().containsKey(counter.getBranch().getId());
        Optional<String> lockReason = locks.lockOf(entry, facts).map(LedgerEntryLocks.Lock::message);
        return new LedgerEntryDto(entry.getId(), entry.getType(), entry.getMethod(), entry.getEntryDate(),
                entry.getCreatedAt(), entry.getAmount(),
                branch == null ? null : branch.getId(),
                branch == null ? null : nameOrHidden(branch.getName(), hidden),
                register == null ? null : register.getId(),
                register == null ? null : nameOrHidden(register.getName(), hidden),
                counter == null ? null : counter.getId(),
                counter == null ? null : nameOrHidden(counter.getName(), counterHidden),
                bank == null ? null : bank.getId(), bank == null ? null : bank.getName(),
                category == null ? null : category.getId(), category == null ? null : category.getName(),
                entry.getDescription(), settlement != null, settlement == null ? null : settlement.getId(),
                entry.getCommission().setScale(LedgerAmounts.DECIMALS),
                entry.getRefundDeducted().setScale(LedgerAmounts.DECIMALS),
                entry.getCreatedBy(), entry.getCancelledAt(), entry.getCancelledBy(), entry.getCancelReason(),
                lockReason.isEmpty(), lockReason.orElse(null), entry.getVersion(),
                counterBank == null ? null : counterBank.getId(),
                counterBank == null ? null : counterBank.getName(),
                customerOf == null ? null : customerOf.getCustomerName(),
                customerOf == null ? null : customerOf.getCustomerPhone(),
                entry.getExpectedCommission() == null ? null : LedgerAmounts.scaled(entry.getExpectedCommission()),
                customerOf != null && customerOf.isInstalmentPlan() ? customerOf.getId() : null,
                entry.getCheckedAt(), entry.getCheckedBy(),
                entry.getCancelledAt() == null && locks.managesEveryBranch(entry, facts),
                !entry.isInstalmentPlan() && LedgerEntryLocks.isDayClosed(entry, facts));
    }

    private static String nameOrHidden(String name, boolean hidden) {
        return hidden ? LedgerEntrySnapshot.HIDDEN_BRANCH : name;
    }
}
