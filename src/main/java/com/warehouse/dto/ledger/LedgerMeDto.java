package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerLevel;

import java.util.Map;

/** Oturum açan kişinin Günlük yetkisi; {@code levels} mağaza kimliğinden seviyeye. */
public record LedgerMeDto(boolean admin, boolean hasAccess, Map<Long, LedgerLevel> levels) {
}
