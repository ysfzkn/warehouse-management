package com.warehouse.dto.ledger;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/**
 * "İşlem kayıtları" satırı: kim, ne zaman, neyi neye çevirdi.
 *
 * @param subjectType ENTRY ya da CLOSING (gün kapanışı)
 * @param before      işlemden önceki hâl; girişte ve gün kapatmada boş
 * @param after       işlemden sonraki hâl; iptalde ve günü açmada boş
 * @param entry       kaydın şimdiki hâli; gün kapanışında boş
 */
public record LedgerAuditDto(Long id, String subjectType, Long subjectId, String action, String changedBy,
                             LocalDateTime changedAt, String reason, JsonNode before, JsonNode after,
                             LedgerEntryDto entry) {
}
