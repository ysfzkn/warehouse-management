package com.warehouse.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.warehouse.enums.SlipStockDecision;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Depot exit: goods leave the warehouse into a service company's hands before anyone
 * knows which driver will carry them onward.
 *
 * <p>Deliberately not a variant of {@link StockTransferCreateRequest}. That form's whole
 * point is that a driver, a TC number and a plate are mandatory; adding a flag that turns
 * those four off would make the ordinary transfer form one boolean away from accepting a
 * shipment with no carrier at all. Two request types, two sets of rules, no shared escape
 * hatch — the recipient fields that are optional there are mandatory here and vice versa.</p>
 */
@Data
public class ServiceHandoverRequest {

    @NotNull(message = "Çıkış deposu zorunludur")
    private Long sourceWarehouseId;

    // ── Malı devralan taraf ───────────────────────────────────────────────────

    /*
     * Both parties are optional, and that is the point of the paper.
     *
     * The receipt is printed at the counter while the courier waits, and often nobody has
     * time to type who is standing there — the two signature blocks get filled in by hand.
     * Leaving them empty here prints ruled lines to write on; filling them in prints the
     * names. What must not happen is the form refusing to print because a name is missing.
     */
    @Size(max = 150, message = "Teslim alan adı 150 karakteri aşamaz")
    private String handoverToName;

    @Size(max = 30, message = "Teslim alan telefonu 30 karakteri aşamaz")
    private String handoverToPhone;

    @Size(max = 150, message = "Teslim eden adı 150 karakteri aşamaz")
    private String handedOverBy;

    // ── Malın gideceği müşteri ────────────────────────────────────────────────

    @NotBlank(message = "Müşteri adı soyadı zorunludur")
    @Size(max = 150, message = "Müşteri adı 150 karakteri aşamaz")
    private String customerFullName;

    @NotBlank(message = "Müşteri telefonu zorunludur")
    @Size(max = 20, message = "Müşteri telefonu 20 karakteri aşamaz")
    private String customerPhone;

    @NotBlank(message = "Müşteri adresi zorunludur")
    @Size(max = 500, message = "Müşteri adresi 500 karakteri aşamaz")
    private String customerAddress;

    /** Optional link to the order this shipment fulfils. */
    private Long orderId;

    /**
     * "Siparişe bağlama" seçildi mi? Telefonu eşleşen açık sipariş varken ne bu ne de
     * {@link #orderId} geldiyse makbuz kesilmez; sessizce kesilseydi aynı mal hem burada hem
     * sipariş teslim edilince stoktan düşerdi. {@link #orderId} doluysa bakılmaz.
     */
    private Boolean orderLinkDeclined;

    /** Optional link to the recipient's e-commerce customer record. */
    private Long customerId;

    // ── Belge ─────────────────────────────────────────────────────────────────

    /**
     * Bu çıkış için önceden elle yazılmış fişin numarası; elle fiş yoksa {@code null}. Doluysa
     * {@link #handedOverAt} zorunludur, {@link #scheduledDeliveryAt} verilemez: mal çoktan çıkmıştır.
     */
    @Size(max = 50, message = "Fiş numarası 50 karakteri aşamaz")
    private String paperSlipNo;

    /** When the goods physically changed hands. Defaults to now when omitted. */
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime handedOverAt;

    /**
     * İleri tarihli teslimat: makbuz bugün kesiliyor, mal bu tarihte teslim edilecek.
     *
     * <p>Dolu geldiğinde çıkış "planlı" hâle geçer — mal rezerve edilir ama stoktan düşmez,
     * düşüm teslimat onaylandığında olur. Tarihten bir gün önce ve teslim günü hatırlatma
     * gönderilir.</p>
     *
     * <p>{@link #handedOverAt} ile aynı anda dolu olması bir çelişki değil, iki ayrı olgu:
     * ilki belgenin düzenlendiği an, bu ise malın gideceği gün. Yine de planlı çıkışta
     * ilkini geçmişe çekmek anlamsız olduğundan servis katmanı belge tarihini "şimdi"ye
     * sabitler.</p>
     */
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime scheduledDeliveryAt;

    @Size(max = 500, message = "Not 500 karakteri aşamaz")
    private String notes;

    @Valid
    @NotEmpty(message = "En az bir ürün seçmelisiniz")
    private List<Item> items;

    /** Uyarıda onaylanan eksikler; sunucunun hesapladığı eksik daha büyükse yeniden sorulur. */
    @Valid
    private List<@NotNull(message = "Eksik onayı boş olamaz") AcknowledgedShortage> acknowledgedShortages;

    @Data
    public static class Item {
        private Long stockId;

        @NotNull(message = "Ürün zorunludur")
        private Long productId;

        @NotNull(message = "Adet zorunludur")
        @Min(value = 1, message = "Adet en az 1 olmalıdır")
        private Integer quantity;

        /**
         * Elle fişin tarihinden sonra stok elle düzeltildiyse ne yapılacağı; düzeltme yoksa {@code null}
         * kalabilir. Düzeltme varken {@code null} gelirse kayıt durur ve seçim istenir. Yalnızca yeni
         * girilen fişte sorulur: makbuz düzeltilirken kalem, girilirken yapılan seçimi korur.
         */
        private SlipStockDecision stockDecision;
    }
}
