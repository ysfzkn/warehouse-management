package com.warehouse.dto.ledger;

import java.util.List;

/** {@code skipped}: arada değişmiş ya da iptal edilmiş, bu yüzden işaretlenmemiş kayıtlar. */
public record CheckResultDto(List<LedgerEntryDto> updated, List<Long> skipped) {
}
