package com.warehouse.dto.ledger;

/**
 * İptal ya da geri alma isteği.
 *
 * @param reason  zorunlu; geçmişte kalır
 * @param version ekrandaki kaydın sürümü
 */
public record CancelRequest(String reason, Long version) {
}
