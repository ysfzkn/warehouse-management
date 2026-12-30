package com.warehouse.dto.ledger;

import java.util.List;

/** Kontrol işareti koyma ({@code checked}) ya da kaldırma. */
public record CheckRequest(Boolean checked, List<Line> entries) {

    /** @param version ekranda görülen sürüm; eskiyse satır işaretlenmez */
    public record Line(Long id, Long version) {
    }
}
