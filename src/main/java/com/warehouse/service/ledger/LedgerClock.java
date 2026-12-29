package com.warehouse.service.ledger;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Günlük'ün saati. "Bugün" sunucunun değil Türkiye'nin günüdür; tek yerden alındığı için
 * testte sabitlenebilir.
 */
@Component
public class LedgerClock {

    private static final ZoneId TURKEY = ZoneId.of("Europe/Istanbul");

    public LocalDate today() {
        return LocalDate.now(TURKEY);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(TURKEY);
    }
}
