package com.warehouse.ledger;

import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Test isteği kurucu: her alan boş başlar, test yalnızca konusu olan alanı yazar. */
final class LedgerRequests {

    UUID requestId = UUID.randomUUID();
    private final LedgerEntryType type;
    private LocalDate date = LedgerTestBase.TODAY;
    private BigDecimal amount = new BigDecimal("100");
    private LedgerPaymentMethod method;
    private Long registerId;
    private Long counterRegisterId;
    private Long bankId;
    private Long categoryId;
    private String description;
    private Long version;

    private LedgerRequests(LedgerEntryType type) {
        this.type = type;
    }

    static LedgerRequests of(LedgerEntryType type) {
        return new LedgerRequests(type);
    }

    LedgerRequests requestId(UUID value) {
        requestId = value;
        return this;
    }

    LedgerRequests on(LocalDate value) {
        date = value;
        return this;
    }

    LedgerRequests amount(String value) {
        amount = value == null ? null : new BigDecimal(value);
        return this;
    }

    LedgerRequests method(LedgerPaymentMethod value) {
        method = value;
        return this;
    }

    LedgerRequests register(Long value) {
        registerId = value;
        return this;
    }

    LedgerRequests counter(Long value) {
        counterRegisterId = value;
        return this;
    }

    LedgerRequests bank(Long value) {
        bankId = value;
        return this;
    }

    LedgerRequests category(Long value) {
        categoryId = value;
        return this;
    }

    LedgerRequests description(String value) {
        description = value;
        return this;
    }

    LedgerRequests version(Long value) {
        version = value;
        return this;
    }

    LedgerEntryRequest build() {
        return new LedgerEntryRequest(requestId, type, date, amount, method, registerId, counterRegisterId,
                bankId, categoryId, description, version);
    }
}
