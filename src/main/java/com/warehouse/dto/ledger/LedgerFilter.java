package com.warehouse.dto.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/**
 * Hareket listesinin süzgeci; boş alan süzmez.
 *
 * @param branchId         aktarımda iki kasadan birinin mağazası; banka ödemesinin mağazası yoktur
 * @param registerId       aktarımda iki kasadan biri
 * @param createdBy        kaydı giren kişinin adı, birebir
 * @param q                açıklama, gider türü ve giren kişide aranan metin
 * @param includeCancelled iptaller de listelenir; toplamlara hiçbir durumda girmez
 * @param bankId           virmanda iki bankadan biri
 * @param unchecked        yalnızca kontrol işareti olmayanlar; iptaller işaretlenemediği için girmez
 */
public record LedgerFilter(
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        Long branchId,
        Long registerId,
        LedgerEntryType type,
        LedgerPaymentMethod method,
        Long bankId,
        Long categoryId,
        String createdBy,
        String q,
        Boolean includeCancelled,
        Boolean unchecked) {

    /** Parametre gönderilmeyince boş gelir; ilkel tür olsaydı istek reddedilirdi. */
    public LedgerFilter {
        includeCancelled = Boolean.TRUE.equals(includeCancelled);
        unchecked = Boolean.TRUE.equals(unchecked);
    }

    /** Bir dönemin, istenirse tek mağazanın, iptal edilmemiş hareketleri. */
    public static LedgerFilter period(LocalDate from, LocalDate to, Long branchId) {
        return new LedgerFilter(from, to, branchId, null, null, null, null, null, null, null, false, false);
    }
}
