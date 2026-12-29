package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.DayViewDto.RegisterDayDto;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.DayClosing;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.repository.ledger.DayClosingRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Kasaların bir gündeki hâli: nakdi, kapanışı ve kilidi. Verilen mağazaların görünür olduğunu
 * çağıran denetler; lazy alanlar okunduğu için bir işlemin içinden çağrılır.
 */
@Component
public class RegisterDayReader {

    private final LedgerAccess access;
    private final CashBalanceService cashBalance;
    private final DayClosingService closingService;
    private final CashRegisterRepository registerRepository;
    private final DayClosingRepository closingRepository;

    public RegisterDayReader(LedgerAccess access, CashBalanceService cashBalance, DayClosingService closingService,
                             CashRegisterRepository registerRepository, DayClosingRepository closingRepository) {
        this.access = access;
        this.cashBalance = cashBalance;
        this.closingService = closingService;
        this.registerRepository = registerRepository;
        this.closingRepository = closingRepository;
    }

    /**
     * O gün açılmış olan kasalar. Pasif kasa yalnızca o gün içinde nakit varsa ya da o gün
     * sayılmışsa listelenir; yoksa içinde kalan para ve geçmiş kapanışı kaybolmuş görünürdü.
     */
    List<RegisterDayDto> read(Set<Long> branchIds, LocalDate date) {
        List<CashRegister> registers = registerRepository.findByBranchIdInOrderByBranchIdAscIdAsc(branchIds).stream()
                .filter(register -> !register.getOpeningDate().isAfter(date))
                .toList();
        List<Long> registerIds = registers.stream().map(CashRegister::getId).toList();
        Map<Long, LedgerLevel> levels = access.levels();
        Map<Long, LocalDate> lockedThrough = cashBalance.lockedThrough(registerIds);
        Map<Long, BigDecimal> balances = cashBalance.balances(registerIds, date);
        Map<Long, DayClosing> closings = closingRepository.findValidOn(registerIds, date).stream()
                .collect(Collectors.toMap(closing -> closing.getRegister().getId(), Function.identity()));
        return registers.stream()
                .filter(register -> register.isActive() || balances.get(register.getId()).signum() != 0
                        || closings.containsKey(register.getId()))
                .map(register -> toDto(register, date, balances.get(register.getId()),
                        closings.get(register.getId()), lockedThrough.get(register.getId()),
                        levels.get(register.getBranch().getId())))
                .toList();
    }

    private RegisterDayDto toDto(CashRegister register, LocalDate date, BigDecimal balance, DayClosing closing,
                                 LocalDate lockedThrough, LedgerLevel level) {
        return new RegisterDayDto(register.getId(), register.getName(), register.getBranch().getName(),
                balance.setScale(LedgerAmounts.DECIMALS),
                closing == null ? null : DayClosingService.toDto(closing, lockedThrough, level),
                closingService.isClosable(register, date, lockedThrough, level),
                CashBalanceService.isLocked(lockedThrough, date));
    }
}
