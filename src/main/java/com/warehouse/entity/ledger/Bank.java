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

/** Kart ve havale paralarının geldiği banka. Kullanılan banka silinmez, pasife alınır. */
@Entity
@Table(name = "banks", uniqueConstraints = @UniqueConstraint(name = "uk_banks_name", columnNames = "name"))
@Getter
@Setter
@NoArgsConstructor
public class Bank {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false)
    private boolean active = true;

    /** Boşluksuz ve büyük harfle. */
    @Column(length = 34)
    private String iban;

    /** Kart kesintisinin yüzdesi; ekran beklenen kesintiyi bununla önerir. */
    @Column(name = "commission_rate", precision = 5, scale = 2)
    private BigDecimal commissionRate;

    /** Başlangıç bakiyesi ve tarihi birlikte dolu ya da boştur; yalnızca yönetici görür. */
    @Column(name = "opening_balance", precision = 14, scale = 2)
    private BigDecimal openingBalance;

    @Column(name = "opening_date")
    private LocalDate openingDate;
}
