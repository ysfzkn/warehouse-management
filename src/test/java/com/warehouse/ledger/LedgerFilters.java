package com.warehouse.ledger;

import com.warehouse.dto.ledger.LedgerFilter;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.time.LocalDate;

/** Test süzgeci kurucu: hiçbir alan süzmeden başlar, test yalnızca konusu olanı yazar. */
final class LedgerFilters {

    private LocalDate from;
    private LocalDate to;
    private Long branchId;
    private Long registerId;
    private LedgerEntryType type;
    private LedgerPaymentMethod method;
    private Long bankId;
    private Long categoryId;
    private String createdBy;
    private String q;
    private boolean includeCancelled;
    private boolean unchecked;

    private LedgerFilters() {
    }

    static LedgerFilters all() {
        return new LedgerFilters();
    }

    LedgerFilters from(LocalDate value) {
        from = value;
        return this;
    }

    LedgerFilters to(LocalDate value) {
        to = value;
        return this;
    }

    LedgerFilters branch(Long value) {
        branchId = value;
        return this;
    }

    LedgerFilters register(Long value) {
        registerId = value;
        return this;
    }

    LedgerFilters type(LedgerEntryType value) {
        type = value;
        return this;
    }

    LedgerFilters method(LedgerPaymentMethod value) {
        method = value;
        return this;
    }

    LedgerFilters bank(Long value) {
        bankId = value;
        return this;
    }

    LedgerFilters category(Long value) {
        categoryId = value;
        return this;
    }

    LedgerFilters createdBy(String value) {
        createdBy = value;
        return this;
    }

    LedgerFilters q(String value) {
        q = value;
        return this;
    }

    LedgerFilters withCancelled() {
        includeCancelled = true;
        return this;
    }

    LedgerFilters unchecked() {
        unchecked = true;
        return this;
    }

    LedgerFilter build() {
        return new LedgerFilter(from, to, branchId, registerId, type, method, bankId, categoryId, createdBy, q,
                includeCancelled, unchecked);
    }
}
