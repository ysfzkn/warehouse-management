package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.InstalmentRequest;
import com.warehouse.dto.ledger.PlanDetailDto.InstalmentDto;
import com.warehouse.dto.ledger.PlanDetailDto.State;
import com.warehouse.entity.ledger.LedgerInstalment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.required;
import static com.warehouse.service.ledger.LedgerChecks.validAmount;

/** Taksit planının hesabı ve biçim kuralları; veritabanına bakmaz. */
final class InstalmentSchedule {

    private static final int MAX_INSTALMENTS = 60;

    private InstalmentSchedule() {
    }

    /** Tahsil edilen para taksitlere en eski vadeden başlayarak dağıtılır. */
    static List<InstalmentDto> allocate(List<LedgerInstalment> rows, BigDecimal collected, LocalDate today) {
        List<InstalmentDto> allocated = new ArrayList<>();
        BigDecimal left = collected;
        for (LedgerInstalment row : rows) {
            BigDecimal paid = left.min(row.getAmount());
            left = left.subtract(paid);
            allocated.add(new InstalmentDto(row.getSeq(), row.getDueDate(), LedgerAmounts.scaled(row.getAmount()),
                    LedgerAmounts.scaled(paid), stateOf(row, paid, today)));
        }
        return allocated;
    }

    private static State stateOf(LedgerInstalment row, BigDecimal paid, LocalDate today) {
        if (paid.compareTo(row.getAmount()) == 0) {
            return State.PAID;
        }
        if (row.getDueDate().isBefore(today)) {
            return State.OVERDUE;
        }
        return paid.signum() > 0 ? State.PARTIAL : State.WAITING;
    }

    /**
     * Denetlenmiş taksitler, tutarları iki ondalıkla.
     *
     * @param total    peşinat dışında kalan tutar
     * @param earliest ilk taksitin en erken vadesi; devreden taksitte vade geçmişte olabilir, boştur
     */
    static List<InstalmentRequest> validated(List<InstalmentRequest> requested, BigDecimal total,
                                             LocalDate earliest) {
        required(requested, "Taksitler");
        if (requested.isEmpty() || requested.size() > MAX_INSTALMENTS) {
            throw invalid("Taksit sayısı 1 ile " + MAX_INSTALMENTS + " arasında olmalıdır. Sayıyı düzeltin.");
        }
        List<InstalmentRequest> rows = requested.stream()
                .map(row -> new InstalmentRequest(required(required(row, "Taksit").dueDate(), "Vade"),
                        validAmount(row.amount())))
                .toList();
        if (earliest != null && rows.get(0).dueDate().isBefore(earliest)) {
            throw invalid("İlk vade satış gününden önce, peşinat varsa satış günüyle aynı olamaz. "
                    + "Daha ileri bir tarih seçin.");
        }
        for (int i = 1; i < rows.size(); i++) {
            if (!rows.get(i).dueDate().isAfter(rows.get(i - 1).dueDate())) {
                throw invalid((i + 1) + ". taksitin vadesi bir öncekinden sonra olmalıdır. Vadeyi düzeltin.");
            }
        }
        BigDecimal sum = rows.stream().map(InstalmentRequest::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.compareTo(total) != 0) {
            throw invalid("Taksitlerin toplamı " + LedgerAmounts.text(total) + " olmalı, şu an "
                    + LedgerAmounts.text(sum) + ". Tutarları düzeltin.");
        }
        return rows;
    }
}
