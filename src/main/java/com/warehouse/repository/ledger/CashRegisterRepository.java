package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.CashRegister;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CashRegisterRepository extends JpaRepository<CashRegister, Long> {
}
