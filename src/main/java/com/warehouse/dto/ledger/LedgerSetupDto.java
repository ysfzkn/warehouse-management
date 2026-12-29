package com.warehouse.dto.ledger;

import java.util.List;

/** Ekranların seçim listeleri. Pasifler de döner: eski kayıtlarda adları görünür. */
public record LedgerSetupDto(List<BranchDto> branches, List<NamedItemDto> banks, List<NamedItemDto> categories) {
}
