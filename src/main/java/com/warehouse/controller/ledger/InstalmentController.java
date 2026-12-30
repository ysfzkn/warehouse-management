package com.warehouse.controller.ledger;

import com.warehouse.constants.ApiPaths;
import com.warehouse.dto.PagedResponse;
import com.warehouse.dto.ledger.PlanDetailDto;
import com.warehouse.dto.ledger.PlanRowDto;
import com.warehouse.dto.ledger.RescheduleRequest;
import com.warehouse.enums.ledger.InstalmentPlanState;
import com.warehouse.service.ledger.InstalmentQueryService;
import com.warehouse.service.ledger.InstalmentService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Taksit planı uçları. Mağaza yetkisi servislerde her istekte denetlenir. */
@RestController
@RequestMapping(ApiPaths.ADMIN_LEDGER_BASE)
@PreAuthorize("hasAnyRole('ADMIN', 'STOCK_IN', 'STOCK_OUT', 'FINANCE')")
public class InstalmentController {

    private final InstalmentQueryService queryService;
    private final InstalmentService instalmentService;

    public InstalmentController(InstalmentQueryService queryService, InstalmentService instalmentService) {
        this.queryService = queryService;
        this.instalmentService = instalmentService;
    }

    @GetMapping("/plans")
    public PagedResponse<PlanRowDto> plans(@RequestParam(required = false) InstalmentPlanState state,
                                           @RequestParam(required = false) String q,
                                           @RequestParam(required = false) Long branchId,
                                           @RequestParam(required = false) Integer page,
                                           @RequestParam(required = false) Integer size) {
        return queryService.plans(state, q, branchId, page, size);
    }

    @GetMapping("/plans/{id}")
    public PlanDetailDto detail(@PathVariable Long id) {
        return queryService.detail(id);
    }

    @PutMapping("/plans/{id}/instalments")
    public PlanDetailDto reschedule(@PathVariable Long id, @RequestBody RescheduleRequest request) {
        return instalmentService.reschedule(id, request);
    }
}
