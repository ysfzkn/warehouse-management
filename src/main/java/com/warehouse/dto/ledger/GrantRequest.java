package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerLevel;

/** {@code level} boşsa kişinin o mağazaya erişimi kaldırılır. */
public record GrantRequest(Long userId, Long branchId, LedgerLevel level) {
}
