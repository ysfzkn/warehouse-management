package com.warehouse.dto.ledger;

import java.util.List;

/** Vade değişikliği. Peşinat dışındaki bütün taksitler gönderilir, ödenmiş olanlar olduğu gibi. */
public record RescheduleRequest(Long version, List<InstalmentRequest> instalments) {
}
