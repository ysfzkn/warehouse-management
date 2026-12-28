package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerLevel;

import java.util.List;

/** Mağaza, soran kişinin oradaki seviyesi ve kasaları. */
public record BranchDto(Long id, String name, boolean active, LedgerLevel level, List<RegisterDto> registers) {
}
