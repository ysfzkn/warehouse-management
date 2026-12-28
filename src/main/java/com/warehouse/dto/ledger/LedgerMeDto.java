package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerLevel;

import java.time.LocalDate;
import java.util.Map;

/**
 * Oturum açan kişinin Günlük yetkisi.
 *
 * @param levels mağaza kimliğinden seviyeye
 * @param today  sunucuya göre bugün; cihazın saat dilimi farklı olabilir
 */
public record LedgerMeDto(boolean admin, boolean hasAccess, Map<Long, LedgerLevel> levels, LocalDate today) {
}
