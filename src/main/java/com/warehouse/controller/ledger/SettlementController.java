package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.PendingBankDto;
import com.warehouse.dto.ledger.SettlementDto;
import com.warehouse.dto.ledger.SettlementRequest;
import com.warehouse.service.ledger.SettlementService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Banka ödemesi uçları. Mağaza yetkisi {@link SettlementService} içinde her istekte denetlenir. */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class SettlementController {

    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = settlementService;
    }

    @GetMapping("/pending")
    public List<PendingBankDto> pending() {
        return settlementService.pending();
    }

    @PostMapping("/settlements")
    public SettlementDto settle(@RequestBody SettlementRequest request) {
        return settlementService.settle(request);
    }

    @GetMapping("/settlements/{id}")
    public SettlementDto detail(@PathVariable Long id) {
        return settlementService.detail(id);
    }

    @PostMapping("/settlements/{id}/cancel")
    public SettlementDto cancel(@PathVariable Long id, @RequestBody CancelRequest request) {
        return settlementService.cancel(id, request);
    }
}
