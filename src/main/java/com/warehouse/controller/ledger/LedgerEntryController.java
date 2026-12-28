package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.service.ledger.LedgerEntryService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Hareket uçları. Mağaza yetkisi {@link LedgerEntryService} içinde her istekte denetlenir. */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class LedgerEntryController {

    private final LedgerEntryService entryService;

    public LedgerEntryController(LedgerEntryService entryService) {
        this.entryService = entryService;
    }

    @PostMapping("/entries")
    public LedgerEntryDto create(@RequestBody LedgerEntryRequest request) {
        return entryService.create(request);
    }
}
