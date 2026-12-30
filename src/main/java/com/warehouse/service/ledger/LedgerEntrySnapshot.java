package com.warehouse.service.ledger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;

import java.math.BigDecimal;
import java.util.Set;

/**
 * Bir hareketin geçmişe yazılan hâli. Mağaza kimlikleri, okuyanın görmediği kasanın adını
 * gizlemek içindir. Tahsilatın planı ve müşterisi yazılmaz: planı görmeyen kişi de bu geçmişi okur. Tarih metin olarak tutulur ki JSON'da {@code 2026-12-28} görünsün.
 */
record LedgerEntrySnapshot(LedgerEntryType type, LedgerPaymentMethod method, String date, BigDecimal amount,
                           Long registerId, String registerName, Long registerBranchId,
                           Long counterRegisterId, String counterRegisterName, Long counterBranchId,
                           Long bankId, String bankName, Long categoryId, String categoryName,
                           String description, Long counterBankId, String counterBankName,
                           String customerName, String customerPhone, BigDecimal expectedCommission,
                           String branchName) {

    /** Görülmeyen mağazanın kasa adı yerine yazılan metin. */
    static final String HIDDEN_BRANCH = "Başka mağaza";

    static LedgerEntrySnapshot of(LedgerEntry entry) {
        CashRegister register = entry.usesRegister() ? entry.getRegister() : null;
        Branch branch = entry.ownerBranch();
        CashRegister counter = entry.getCounterRegister();
        Bank bank = entry.getBank();
        Bank counterBank = entry.getCounterBank();
        ExpenseCategory category = entry.getCategory();
        return new LedgerEntrySnapshot(entry.getType(), entry.getMethod(), entry.getEntryDate().toString(),
                entry.getAmount().setScale(LedgerAmounts.DECIMALS),
                register == null ? null : register.getId(), register == null ? null : register.getName(),
                branch == null ? null : branch.getId(),
                counter == null ? null : counter.getId(), counter == null ? null : counter.getName(),
                counter == null ? null : counter.getBranch().getId(),
                bank == null ? null : bank.getId(), bank == null ? null : bank.getName(),
                category == null ? null : category.getId(), category == null ? null : category.getName(),
                entry.getDescription(),
                counterBank == null ? null : counterBank.getId(),
                counterBank == null ? null : counterBank.getName(),
                entry.getCustomerName(), entry.getCustomerPhone(),
                entry.getExpectedCommission() == null ? null : LedgerAmounts.scaled(entry.getExpectedCommission()),
                branch == null ? null : branch.getName());
    }

    /** Geçmişten okunan bir hâlde görünmeyen mağazaların ve kasalarının adlarını gizler. */
    static void hideNames(JsonNode snapshot, Set<Long> visibleBranchIds) {
        if (snapshot instanceof ObjectNode node) {
            hideName(node, "registerBranchId", "registerName", visibleBranchIds);
            hideName(node, "registerBranchId", "branchName", visibleBranchIds);
            hideName(node, "counterBranchId", "counterRegisterName", visibleBranchIds);
        }
    }

    private static void hideName(ObjectNode node, String branchField, String nameField,
                                 Set<Long> visibleBranchIds) {
        JsonNode branchId = node.path(branchField);
        if (branchId.isNumber() && node.hasNonNull(nameField) && !visibleBranchIds.contains(branchId.longValue())) {
            node.put(nameField, HIDDEN_BRANCH);
        }
    }
}
