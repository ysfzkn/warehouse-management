package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.ExpenseSummaryDto;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.service.ledger.LedgerQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/** Okuma uçları. Mağaza yetkisi {@link LedgerQueryService} içinde her istekte denetlenir. */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class LedgerQueryController {

    private final LedgerQueryService queryService;

    public LedgerQueryController(LedgerQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/day")
    public DayViewDto day(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Long branchId) {
        return queryService.day(date, branchId);
    }

    @GetMapping("/entries")
    public PagedResponse<LedgerEntryDto> entries(@ModelAttribute LedgerFilter filter,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size) {
        return queryService.entries(filter, page, size);
    }

    @GetMapping("/entries/creators")
    public List<String> creators() {
        return queryService.creators();
    }

    @GetMapping("/expenses/summary")
    public ExpenseSummaryDto expenseSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long branchId) {
        return queryService.expenseSummary(from, to, branchId);
    }
}
