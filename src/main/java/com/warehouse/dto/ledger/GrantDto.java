package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerLevel;

import java.util.Map;

/** Bir kişinin mağaza kimliğinden seviyeye yetkileri. Haritada olmayan mağazaya erişimi yoktur. */
public record GrantDto(Long userId, String username, Map<Long, LedgerLevel> levels) {
}
