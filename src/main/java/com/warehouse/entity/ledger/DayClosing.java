package com.warehouse.entity.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Bir kasanın gün sonu sayımı. Geri açılan kapanış silinmez; {@code reopenedAt} dolar.
 *
 * <p>Kasa başına günde tek geçerli kapanış kuralı veritabanında kısmi tekil indekstir
 * (V119); JPA bunu ifade edemez.</p>
 */
@Entity
@Table(name = "day_closings")
@Getter
@Setter
@NoArgsConstructor
public class DayClosing {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "register_id", nullable = false)
    private CashRegister register;

    @Column(name = "closing_date", nullable = false)
    private LocalDate closingDate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal expected;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal counted;

    @Column(name = "closed_by", nullable = false, length = 100)
    private String closedBy;

    @Column(name = "closed_at", nullable = false)
    private LocalDateTime closedAt;

    @Column(name = "reopened_by", length = 100)
    private String reopenedBy;

    @Column(name = "reopened_at")
    private LocalDateTime reopenedAt;

    @Column(name = "reopen_reason", length = 300)
    private String reopenReason;
}
