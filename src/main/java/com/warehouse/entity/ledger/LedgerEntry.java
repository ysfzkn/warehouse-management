package com.warehouse.entity.ledger;

import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.OptimisticLock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Defterdeki tek satır. Silinmez, iptal edilir.
 *
 * <p>Kasa, banka ve gider türü her türde dolu değildir: devreden banka alacağının ve banka
 * ödemesinin kasası yoktur.</p>
 */
@Entity
@Table(name = "ledger_entries", uniqueConstraints = @UniqueConstraint(
        name = "uk_ledger_entries_request", columnNames = {"created_by", "request_id"}))
@Getter
@Setter
@NoArgsConstructor
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private LedgerEntryType type;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private LedgerPaymentMethod method;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "register_id")
    private CashRegister register;

    /** Kasalar arası aktarımda paranın girdiği kasa. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "counter_register_id")
    private CashRegister counterRegister;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bank_id")
    private Bank bank;

    /** Virmanda paranın girdiği banka. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "counter_bank_id")
    private Bank counterBank;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private ExpenseCategory category;

    @Column(length = 300)
    private String description;

    /** Satışın ve planın müşterisi. Tahsilatta boştur; orada plandan okunur. */
    @Column(name = "customer_name", length = 120)
    private String customerName;

    @Column(name = "customer_phone", length = 20)
    private String customerPhone;

    /** Kartta bankanın kesmesi beklenen tutar; girilmediyse boş. Hiçbir toplama girmez. */
    @Column(name = "expected_commission", precision = 14, scale = 2)
    private BigDecimal expectedCommission;

    /** Taksit tahsilatının planı: taksitli satış ya da devreden taksit. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id")
    private LedgerEntry plan;

    @Column(name = "search_text", columnDefinition = "TEXT")
    private String searchText;

    /** Bu satışı kapatan banka ödemesi. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "settlement_id")
    private LedgerEntry settlement;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal commission = BigDecimal.ZERO;

    @Column(name = "refund_deducted", nullable = false, precision = 14, scale = 2)
    private BigDecimal refundDeducted = BigDecimal.ZERO;

    /** Kasa farkını doğuran gün kapanışı. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closing_id")
    private DayClosing closing;

    /** İstemcinin ürettiği kimlik; aynı isteğin ikinci gönderimi yeni kayıt açmaz. */
    @Column(name = "request_id")
    private UUID requestId;

    /** Ad metin olarak saklanır: kullanıcı silinse de kaydı kimin girdiği kalır. */
    @Column(name = "created_by", nullable = false, updatable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Column(name = "cancelled_by", length = 100)
    private String cancelledBy;

    @Column(name = "cancel_reason", length = 300)
    private String cancelReason;

    /** Kontrol işareti kaydı değiştirmez; sürümü de artırmaz. */
    @OptimisticLock(excluded = true)
    @Column(name = "checked_at")
    private LocalDateTime checkedAt;

    @OptimisticLock(excluded = true)
    @Column(name = "checked_by", length = 100)
    private String checkedBy;

    @Version
    @Column(nullable = false)
    private Long version;

    /** Taksitleri olan ve tahsilatların bağlandığı hareket: taksitli satış ya da devreden taksit. */
    public boolean isInstalmentPlan() {
        return type == LedgerEntryType.OPENING_INSTALMENT
                || type == LedgerEntryType.SALE && method == LedgerPaymentMethod.INSTALMENT;
    }
}
