package com.warehouse.ledger;

import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.SettlementRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Banka ödemesi isteği kurucu. Seçilen satışların toplamını ve bankasını ekrandaki gibi
 * satışlardan alır; test yalnızca konusu olan alanı değiştirir.
 */
final class SettlementRequests {

    private UUID requestId = UUID.randomUUID();
    private Long bankId;
    private LocalDate date = LedgerTestBase.TODAY;
    private BigDecimal net;
    private BigDecimal refund = BigDecimal.ZERO;
    private BigDecimal gross;
    private List<Long> entryIds;

    private SettlementRequests() {
    }

    static SettlementRequests of(LedgerEntryDto... sales) {
        SettlementRequests request = new SettlementRequests();
        request.bankId = sales[0].bankId();
        request.gross = Arrays.stream(sales).map(LedgerEntryDto::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        request.net = request.gross;
        request.entryIds = Arrays.stream(sales).map(LedgerEntryDto::id).toList();
        return request;
    }

    SettlementRequests requestId(UUID value) {
        requestId = value;
        return this;
    }

    SettlementRequests bank(Long value) {
        bankId = value;
        return this;
    }

    SettlementRequests on(LocalDate value) {
        date = value;
        return this;
    }

    SettlementRequests net(String value) {
        net = decimal(value);
        return this;
    }

    SettlementRequests refund(String value) {
        refund = decimal(value);
        return this;
    }

    SettlementRequests gross(String value) {
        gross = decimal(value);
        return this;
    }

    SettlementRequests entries(List<Long> value) {
        entryIds = value;
        return this;
    }

    SettlementRequest build() {
        return new SettlementRequest(requestId, bankId, date, net, refund, gross, entryIds);
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
