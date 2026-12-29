package com.warehouse.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.time.LocalDateTime;

/**
 * Bir sipariş kaleminin bir stok satırından ayırdığı adet: siparişin payı.
 *
 * <p>Sipariş kalemi tek stok satırı gösterebiliyor; birden çok depodan ayrılan kalemin ve
 * üyeleri ayrı ayrı ayrılan setin dağılımı burada tutuluyor. Pay ne kadarının çıktığını ve
 * ne kadarının serbest bırakıldığını da bilir, böylece aynı adet stoktan iki kez düşemez.</p>
 *
 * <p>Stok satırı silinebildiği için {@code stockId} bilerek ilişki değil, düz numara.</p>
 */
@Entity
@Table(name = "order_stock_allocations", indexes = {
    @Index(name = "idx_order_stock_allocations_item", columnList = "order_item_id"),
    @Index(name = "idx_order_stock_allocations_stock", columnList = "stock_id")
})
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = false, onlyExplicitlyIncluded = true)
@ToString(exclude = "orderItem")
public class OrderStockAllocation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_item_id", nullable = false, updatable = false)
    @OnDelete(action = OnDeleteAction.CASCADE)
    private OrderItem orderItem;

    /** Set kaleminde setin değil, üyenin ürünü. */
    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "stock_id", nullable = false)
    private Long stockId;

    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;

    @Min(0)
    @Column(nullable = false)
    private int quantity;

    @Min(0)
    @Column(name = "shipped_quantity", nullable = false)
    private int shippedQuantity;

    @Min(0)
    @Column(name = "released_quantity", nullable = false)
    private int releasedQuantity;

    /** Gerçek dağılımı bilinmeyen eski siparişten, kalemin tek stok satırına bakılarak üretildi. */
    @Column(nullable = false)
    private boolean legacy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    /** Siparişin bu stok satırında hâlâ ayrılmış duran adedi. */
    public int remaining() {
        return quantity - shippedQuantity - releasedQuantity;
    }

    /** Veritabanındaki kısıtın aynısı; testlerin H2 şemasında o kısıt yok. */
    @AssertTrue(message = "Çıkan ve serbest kalan adet, ayrılan adedi aşamaz")
    protected boolean isUsedWithinQuantity() {
        return remaining() >= 0;
    }
}
