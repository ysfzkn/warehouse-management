package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.Bank;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BankRepository extends JpaRepository<Bank, Long> {
}
