package com.warehouse.service.ledger;

import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;

import java.util.Optional;

/** Günlük servislerinin ortak istek denetimleri. */
final class LedgerChecks {

    /** Açıklama ve sebep sütunlarının genişliği. */
    static final int MAX_TEXT_LENGTH = 300;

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

    /** Aynı kişi bu {@code requestId} ile daha önce başka tür bir kayıt açmış. */
    static WarehouseManagementException requestIdTaken() {
        return invalid("Bu istek kimliği başka bir kayıtta kullanılmış. Pencereyi kapatıp yeniden açın.");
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
