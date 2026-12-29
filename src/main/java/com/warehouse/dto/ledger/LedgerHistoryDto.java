package com.warehouse.dto.ledger;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/** Geçmişteki tek değişiklik. {@code before} eklemede, {@code after} kaldırmada ve iptalde boştur. */
public record LedgerHistoryDto(String action, String changedBy, LocalDateTime changedAt, String reason,
                               JsonNode before, JsonNode after) {
}
