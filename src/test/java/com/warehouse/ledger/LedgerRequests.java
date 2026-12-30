package com.warehouse.ledger;

import com.warehouse.dto.ledger.InstalmentRequest;
import com.warehouse.dto.ledger.LedgerEntryRequest;
import com.warehouse.dto.ledger.LedgerEntryRequest.DownPayment;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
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
    private Long counterBankId;
    private String customerName;
    private String customerPhone;
    private BigDecimal expectedCommission;
    private Long planId;
    private Long branchId;
    private DownPayment downPayment;
    private List<InstalmentRequest> instalments;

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

    LedgerRequests counterBank(Long value) {
        counterBankId = value;
        return this;
    }

    LedgerRequests customer(String name, String phone) {
        customerName = name;
        customerPhone = phone;
        return this;
    }

    LedgerRequests commission(String value) {
        expectedCommission = value == null ? null : new BigDecimal(value);
        return this;
    }

    /** Kart, havale ve hesap hareketinde kasa yerine mağaza. */
    LedgerRequests branch(Long value) {
        branchId = value;
        registerId = null;
        return this;
    }

    LedgerRequests plan(Long value) {
        planId = value;
        return this;
    }

    LedgerRequests down(String value, LedgerPaymentMethod how, Long bank) {
        downPayment = new DownPayment(new BigDecimal(value), how, bank, null);
        return this;
    }

    LedgerRequests noPlanFields() {
        downPayment = null;
        instalments = null;
        return this;
    }

    LedgerRequests due(LocalDate dueDate, String value) {
        instalments = instalments == null ? new ArrayList<>() : instalments;
        instalments.add(new InstalmentRequest(dueDate, new BigDecimal(value)));
        return this;
    }

    LedgerEntryRequest build() {
        return new LedgerEntryRequest(requestId, type, date, amount, method, registerId, counterRegisterId,
                bankId, categoryId, description, version, counterBankId, customerName, customerPhone,
                expectedCommission, planId, downPayment, instalments, branchId);
    }
}
