package com.warehouse.dto.ledger;

/**
 * Kasanın başka mağazaya taşınması.
 *
 * @param branchId    taşınacağı mağaza
 * @param name        yeni mağazadaki adı
 * @param keepHistory eski kayıtlar eski mağazada mı kalsın; varsayılanı yoktur, geçmiş toplamları değiştirir
 */
public record RegisterMoveRequest(Long branchId, String name, Boolean keepHistory, Long version) {
}
