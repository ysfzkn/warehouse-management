package com.warehouse.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Entity
@Table(name = "stock_transfer_items")
@Data
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(callSuper = false)
@ToString(exclude = {"transfer", "product", "photo"})
public class StockTransferItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull(message = "Transfer reference is required")
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "stock_transfer_id", nullable = false)
    private StockTransfer transfer;

    @NotNull(message = "Product is required")
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(name = "stock_id")
    private Long stockId;

    @NotNull(message = "Quantity is required")
    @Min(value = 1, message = "Quantity must be at least 1")
    @Column(nullable = false)
    private Integer quantity;

    /** Returned against this line so far; never more than {@link #quantity}. */
    @Column(name = "returned_quantity", nullable = false)
    private Integer returnedQuantity = 0;

    /**
     * Adedin bağlı siparişin payından karşılanan kısmı. Sevkiyat yoldayken bu kadarının
     * rezervesini sipariş tutar; sevkiyatın kendi rezervesi yalnızca kalanı kapsar.
     */
    @Min(0)
    @Column(name = "order_quantity", nullable = false)
    private int orderQuantity;

    /**
     * {@link #orderQuantity} adedinin, stoktan bu sevkiyatla değil siparişin kendi teslimiyle
     * (panel ya da kargo) düşmüş kısmı. Kalem azaltılınca ya da silinince stoğa geri konmaz;
     * konsaydı rafta olmayan mal kayda girerdi.
     *
     * <p>Yoldaki sevkiyatta, sahiplendiği payın sipariş teslim edilirken düşmüş kısmıdır: sevkiyat
     * kapanırken bu adet stoktan yeniden düşmez ve sonradan geri gelen maldan karşılanmaz.</p>
     */
    @Min(0)
    @Column(name = "deducted_by_order", nullable = false)
    private int deductedByOrder;

    /**
     * Sevkiyatın kendi malının, yoldayken iade yüzünden kapanan siparişten devraldığı kısmı. Bu
     * adedi sevkiyat kapanırken kendisi düşer; siparişin kendi tesliminde düşen adet başka maldır.
     * Kapandıktan sonra da durur: silinen bir fişin boşalttığı adet bu malın yerine yazılamaz.
     * Sevkiyat iptal edilince 0'a döner.
     */
    @Min(0)
    @Column(name = "released_by_order", nullable = false)
    private int releasedByOrder;

    /**
     * Bu kalemin stoğu 0'ın altına ittiği adet. Çıkış tamamlanınca ve makbuz düzeltilince satırın
     * o anki hâline göre yeniden yazılır; mal hâlâ depodayken 0'dır. Satır bu eksik kapandıktan sonra
     * yeniden eksiye inerse 0'a döner.
     */
    @Min(0)
    @Column(name = "shortage_quantity", nullable = false)
    private int shortageQuantity;

    /**
     * Kullanıcının "stok zaten düzeltilmiş, yalnızca makbuza yaz" seçimiyle stoğa dokunmadan
     * yazılan adet. {@link #deductedByOrder} ile aynı adedi saymaz: o, siparişin kendi tesliminde
     * stoktan düşmüştür. İkisinin toplamı kalemi aşamaz.
     */
    @Min(0)
    @Column(name = "untouched_quantity", nullable = false)
    private int untouchedQuantity;

    /** Stoktan bu sevkiyatla düşen adet; silinince ya da azaltılınca stoğa yalnızca bu kadarı döner. */
    public int deductedHere() {
        return quantity - deductedByOrder - untouchedQuantity;
    }

    /** Siparişe yazılı olmayan ve siparişin tesliminde düşmüş malla eşleşebilecek adet. */
    public int mayMatchDelivery() {
        return quantity - orderQuantity - releasedByOrder;
    }

    /** Siparişin payından bu sevkiyatın kendisinin kapattığı adet. */
    public int closedShare() {
        return orderQuantity - deductedByOrder;
    }

    @OneToOne(mappedBy = "item", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private StockTransferItemPhoto photo;

    public void setPhoto(StockTransferItemPhoto photo) {
        if (photo != null) {
            photo.setItem(this);
        }
        this.photo = photo;
    }
}


