package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingDto;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.service.ledger.DayClosingService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Gün kapatma uçları. Mağaza yetkisi {@link DayClosingService} içinde her istekte denetlenir. */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class DayClosingController {

    private final DayClosingService closingService;

    public DayClosingController(DayClosingService closingService) {
        this.closingService = closingService;
    }

    @PostMapping("/closings")
    public DayClosingDto close(@RequestBody DayClosingRequest request) {
        return closingService.close(request);
    }

    /** İstekteki sürüm kullanılmaz; kapanış yalnızca açılabilir. */
    @PostMapping("/closings/{id}/reopen")
    public DayClosingDto reopen(@PathVariable Long id, @RequestBody CancelRequest request) {
        return closingService.reopen(id, request);
    }
}
