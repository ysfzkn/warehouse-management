package com.warehouse.dto.ledger;

/**
 * Müşteri adı önerisi. {@code phone} boş olabilir. {@code registered}: sistemde kayıtlı müşteri;
 * değilse ad daha önce Günlük'e yazılmıştır.
 */
public record CustomerDto(String name, String phone, boolean registered) {
}
