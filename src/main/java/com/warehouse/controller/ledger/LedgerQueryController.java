package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.CustomerDto;
import com.warehouse.dto.ledger.DayViewDto;
import com.warehouse.dto.ledger.ExpenseSummaryDto;
import com.warehouse.dto.ledger.LedgerAuditDto;
import com.warehouse.dto.ledger.LedgerAuditFilter;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.service.ledger.CustomerSuggestionService;
import com.warehouse.service.ledger.LedgerAuditService;
import com.warehouse.service.ledger.LedgerQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.BindingResult;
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

    /** Yanlış türde parametreye öteki uçların verdiği cevabın metni. */
    private static final String BAD_PARAMETER = "İstek geçersiz. Lütfen gönderilen parametreleri kontrol edin.";

    private final LedgerQueryService queryService;
    private final CustomerSuggestionService customerService;
    private final LedgerAuditService auditService;

    public LedgerQueryController(LedgerQueryService queryService, CustomerSuggestionService customerService,
                                 LedgerAuditService auditService) {
        this.queryService = queryService;
        this.customerService = customerService;
        this.auditService = auditService;
    }

    @GetMapping("/day")
    public DayViewDto day(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Long branchId) {
        return queryService.day(date, branchId);
    }

    /** {@code binding} olmasaydı yanlış türdeki süzgeç hata kodsuz ve İngilizce bir cevapla dönerdi. */
    @GetMapping("/entries")
    public PagedResponse<LedgerEntryDto> entries(@ModelAttribute LedgerFilter filter, BindingResult binding,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size) {
        if (binding.hasErrors()) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR, BAD_PARAMETER);
        }
        return queryService.entries(filter, page, size);
    }

    /** İşlem kayıtları: kim, ne zaman, neyi değiştirdi. */
    @GetMapping("/audit")
    public PagedResponse<LedgerAuditDto> audit(@ModelAttribute LedgerAuditFilter filter, BindingResult binding,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size) {
        if (binding.hasErrors()) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR, BAD_PARAMETER);
        }
        return auditService.list(filter, page, size);
    }

    @GetMapping("/audit/people")
    public List<String> auditPeople() {
        return auditService.people();
    }

    @GetMapping("/entries/creators")
    public List<String> creators() {
        return queryService.creators();
    }

    @GetMapping("/customers")
    public List<CustomerDto> customers(@RequestParam(required = false) String q) {
        return customerService.suggest(q);
    }

    @GetMapping("/expenses/summary")
    public ExpenseSummaryDto expenseSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long branchId) {
        return queryService.expenseSummary(from, to, branchId);
    }
}
