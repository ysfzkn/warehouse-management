package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.BankDto;
import com.warehouse.dto.ledger.BankMovementDto;
import com.warehouse.dto.ledger.BankRequest;
import com.warehouse.service.ledger.BankMovementService;
import com.warehouse.service.ledger.BankService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** Banka uçları. Yetki servislerde her istekte denetlenir; bakiye yalnızca yöneticiye döner. */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class BankController {

    private final BankService bankService;
    private final BankMovementService movementService;

    public BankController(BankService bankService, BankMovementService movementService) {
        this.bankService = bankService;
        this.movementService = movementService;
    }

    @PostMapping("/banks")
    public BankDto create(@RequestBody BankRequest request) {
        return bankService.create(request);
    }

    @PutMapping("/banks/{id}")
    public BankDto update(@PathVariable Long id, @RequestBody BankRequest request) {
        return bankService.update(id, request);
    }

    @GetMapping("/banks/{id}/movements")
    public PagedResponse<BankMovementDto> movements(
            @PathVariable Long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return movementService.movements(id, from, to, page, size);
    }
}
