package com.warehouse.dto.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Bir günün defteri; satırlar yeniden eskiye, iptaller hariç.
 *
 * @param transfers satış ya da gider olmayanlar: banka ödemesi, bankaya yatırma, para koyma ve
 *                  alma, aktarım, kasa farkı, virman ve hesaba giren ya da çıkan diğer para
 */
public record DayViewDto(
        LocalDate date,
        LedgerTotalsDto totals,
        List<LedgerEntryDto> income,
        List<LedgerEntryDto> expenses,
        List<LedgerEntryDto> transfers,
        List<RegisterDayDto> registers,
        List<LedgerEntryDto> collections,
        ChecksDto checks,
        DueInstalmentsDto dueInstalments) {

    /** O gün gösterilen kayıtların kaçının kontrol edildiği. */
    public record ChecksDto(int total, int checked) {
    }

    /** Bugüne göre vadesi geçen ve bugün dolan taksitler; sayılar plan sayısıdır. */
    public record DueInstalmentsDto(long overdueCount, BigDecimal overdueAmount, long todayCount,
                                    BigDecimal todayAmount) {
    }

    /**
     * Bir kasanın o günü.
     *
     * @param balance  gün sonunda kasada olması gereken nakit; kapanmış günde sayılan tutardır
     * @param closing  o günün geri açılmamış kapanışı; yoksa boş
     * @param closable isteyen kişi bu günü şimdi kapatabilir
     * @param locked   gün kapalı: kendi kapanışıyla ya da daha sonraki bir günün kapanışıyla
     */
    public record RegisterDayDto(
            Long registerId,
            String registerName,
            String branchName,
            BigDecimal balance,
            DayClosingDto closing,
            boolean closable,
            boolean locked) {
    }
}
