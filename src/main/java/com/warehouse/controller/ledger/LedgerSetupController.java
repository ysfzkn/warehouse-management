package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.ledger.BranchDto;
import com.warehouse.dto.ledger.GrantDto;
import com.warehouse.dto.ledger.GrantRequest;
import com.warehouse.dto.ledger.LedgerMeDto;
import com.warehouse.dto.ledger.LedgerSetupDto;
import com.warehouse.dto.ledger.NamedItemDto;
import com.warehouse.dto.ledger.NamedItemRequest;
import com.warehouse.dto.ledger.RegisterDto;
import com.warehouse.dto.ledger.RegisterMoveRequest;
import com.warehouse.dto.ledger.RegisterRequest;
import com.warehouse.service.ledger.LedgerSetupService;
import com.warehouse.service.ledger.RegisterMoveService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Günlük'ün tanım uçları. Rol kuralı yalnızca kimin kapıyı çalabileceğini söyler; yönetici ve
 * mağaza yetkisi {@link LedgerSetupService} içinde her istekte denetlenir.
 */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class LedgerSetupController {

    private final LedgerSetupService setupService;
    private final RegisterMoveService registerMoveService;

    public LedgerSetupController(LedgerSetupService setupService, RegisterMoveService registerMoveService) {
        this.setupService = setupService;
        this.registerMoveService = registerMoveService;
    }

    @GetMapping("/me")
    public LedgerMeDto me() {
        return setupService.me();
    }

    @GetMapping("/setup")
    public LedgerSetupDto setup() {
        return setupService.setup();
    }

    @PostMapping("/branches")
    public BranchDto createBranch(@RequestBody NamedItemRequest request) {
        return setupService.createBranch(request);
    }

    @PutMapping("/branches/{id}")
    public BranchDto updateBranch(@PathVariable Long id, @RequestBody NamedItemRequest request) {
        return setupService.updateBranch(id, request);
    }

    @PostMapping("/registers")
    public RegisterDto createRegister(@RequestBody RegisterRequest request) {
        return setupService.createRegister(request);
    }

    @PutMapping("/registers/{id}")
    public RegisterDto updateRegister(@PathVariable Long id, @RequestBody RegisterRequest request) {
        return setupService.updateRegister(id, request);
    }

    @PostMapping("/registers/{id}/move")
    public RegisterDto moveRegister(@PathVariable Long id, @RequestBody RegisterMoveRequest request) {
        return registerMoveService.move(id, request);
    }

    @PostMapping("/categories")
    public NamedItemDto createCategory(@RequestBody NamedItemRequest request) {
        return setupService.createCategory(request);
    }

    @PutMapping("/categories/{id}")
    public NamedItemDto updateCategory(@PathVariable Long id, @RequestBody NamedItemRequest request) {
        return setupService.updateCategory(id, request);
    }

    @GetMapping("/grants")
    public List<GrantDto> grants() {
        return setupService.grants();
    }

    @PutMapping("/grants")
    public GrantDto saveGrant(@RequestBody GrantRequest request) {
        return setupService.saveGrant(request);
    }
}
