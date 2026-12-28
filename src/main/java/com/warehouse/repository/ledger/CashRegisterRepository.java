package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.CashRegister;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CashRegisterRepository extends JpaRepository<CashRegister, Long> {

    List<CashRegister> findByBranchIdOrderById(Long branchId);
}
