package com.warehouse.dto.ledger;

/** Mağaza, banka ya da gider türü. {@code active} verilmezse yeni kayıt etkin olur, eskisi değişmez. */
public record NamedItemRequest(String name, Boolean active) {
}
