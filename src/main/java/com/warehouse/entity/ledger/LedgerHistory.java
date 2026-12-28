package com.warehouse.entity.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** Günlük'te kimin neyi neye çevirdiği. Yalnızca eklenir, güncellenmez ve silinmez. */
@Entity
@Table(name = "ledger_history")
@Getter
@Setter
@NoArgsConstructor
public class LedgerHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "subject_type", nullable = false, updatable = false, length = 20)
    private String subjectType;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private Long subjectId;

    @Column(nullable = false, updatable = false, length = 30)
    private String action;

    @Column(name = "changed_by", nullable = false, updatable = false, length = 100)
    private String changedBy;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private LocalDateTime changedAt;

    @Column(updatable = false, length = 300)
    private String reason;

    @Column(name = "before_json", updatable = false, columnDefinition = "TEXT")
    private String beforeJson;

    @Column(name = "after_json", updatable = false, columnDefinition = "TEXT")
    private String afterJson;
}
