package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.NamedItemDto;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.util.Locales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.stream.Stream;

/** Günlük servislerinin ortak istek denetimleri. */
final class LedgerChecks {

    /** Açıklama ve sebep sütunlarının genişliği. */
    static final int MAX_TEXT_LENGTH = 300;
    private static final int MAX_NAME_LENGTH = 100;

    private LedgerChecks() {
    }

    static <T> T required(T value, String field) {
        if (value == null) {
            throw new WarehouseManagementException(ErrorCode.REQUIRED_FIELD_MISSING, field);
        }
        return value;
    }

    static <T> T found(Optional<T> record) {
        return record.orElseThrow(() -> new WarehouseManagementException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    static WarehouseManagementException invalid(String message) {
        return new WarehouseManagementException(ErrorCode.INVALID_VALUE, message);
    }

    static void requireOrdered(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw invalid("Başlangıç tarihi bitiş tarihinden sonra olamaz. Tarihleri düzeltin.");
        }
    }

    /** Aynı kişi bu {@code requestId} ile daha önce başka tür bir kayıt açmış. */
    static WarehouseManagementException requestIdTaken() {
        return invalid("Bu istek kimliği başka bir kayıtta kullanılmış. Pencereyi kapatıp yeniden açın.");
    }

    /** Sıfırdan büyük tutar, iki ondalıkla. */
    static BigDecimal validAmount(BigDecimal amount) {
        required(amount, "Tutar");
        if (amount.signum() <= 0 || !LedgerAmounts.isStorable(amount)) {
            throw invalid("Tutar sıfırdan büyük ve en fazla iki ondalıklı olmalıdır. Tutarı düzeltin.");
        }
        return amount.setScale(LedgerAmounts.DECIMALS);
    }

    /**
     * Ad kırpılır; Türkçe büyük/küçük harf kuralıyla aynı olan iki ad mükerrer sayılır
     * ("IŞIK" ile "ışık" aynıdır).
     */
    static String uniqueName(String raw, Long selfId, Stream<NamedItemDto> existing) {
        String name = required(raw, "Ad").strip();
        if (name.isEmpty()) {
            throw new WarehouseManagementException(ErrorCode.REQUIRED_FIELD_MISSING, "Ad");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw invalid("Ad en fazla " + MAX_NAME_LENGTH + " karakter olabilir.");
        }
        String key = name.toLowerCase(Locales.TR);
        if (existing.anyMatch(other -> !other.id().equals(selfId)
                && other.name().strip().toLowerCase(Locales.TR).equals(key))) {
            throw new WarehouseManagementException(ErrorCode.DUPLICATE_KEY, "Bu ad zaten kullanılıyor: " + name);
        }
        return name;
    }

    /** İptal ve geri açmanın zorunlu sebebi, kenar boşlukları atılmış. */
    static String validReason(String raw) {
        String reason = required(raw == null || raw.isBlank() ? null : raw.strip(), "Sebep");
        if (reason.length() > MAX_TEXT_LENGTH) {
            throw invalid("Sebep en fazla " + MAX_TEXT_LENGTH + " karakter olabilir. Kısaltın.");
        }
        return reason;
    }
}
