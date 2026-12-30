package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;

import java.time.LocalDate;

/**
 * "İşlem kayıtları" süzgeci; boş alan süzmez.
 *
 * @param from      işlemin yapıldığı ilk gün, dahil; kaydın kendi tarihi değildir
 * @param to        işlemin yapıldığı son gün, dahil
 * @param action    CREATE, UPDATE, CANCEL, CLOSE ya da REOPEN
 * @param type      kaydın türü; verilirse gün kapanışları gelmez
 * @param changedBy işlemi yapan kişi
 * @param q         kaydın metninde ve yazılan sebepte aranır
 */
public record LedgerAuditFilter(LocalDate from, LocalDate to, Long branchId, String action, LedgerEntryType type,
                                String changedBy, String q) {
}
