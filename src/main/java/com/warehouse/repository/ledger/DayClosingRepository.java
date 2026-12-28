package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.DayClosing;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DayClosingRepository extends JpaRepository<DayClosing, Long> {
}
