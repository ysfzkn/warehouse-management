package com.warehouse.entity.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Planın bir vadesi. Ne kadarının ödendiği saklanmaz, planın tahsilatlarından hesaplanır. */
@Entity
@Table(name = "ledger_instalments", uniqueConstraints = @UniqueConstraint(
        name = "uk_ledger_instalments_plan_seq", columnNames = {"plan_id", "seq"}))
@Getter
@Setter
@NoArgsConstructor
public class LedgerInstalment {

    /** Satışla birlikte alınan peşinatın sırası. */
    public static final int DOWN_PAYMENT_SEQ = 0;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "plan_id", nullable = false, updatable = false)
    private Long planId;

    @Column(nullable = false, updatable = false)
    private int seq;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    public LedgerInstalment(Long planId, int seq, LocalDate dueDate, BigDecimal amount) {
        this.planId = planId;
        this.seq = seq;
        this.dueDate = dueDate;
        this.amount = amount;
    }

    public boolean isDownPayment() {
        return seq == DOWN_PAYMENT_SEQ;
    }
}
