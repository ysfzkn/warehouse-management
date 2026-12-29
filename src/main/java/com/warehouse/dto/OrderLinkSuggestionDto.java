package com.warehouse.dto;

import com.warehouse.enums.OrderStatus;

import java.util.List;

/**
 * Makbuzun bağlanabileceği bir sipariş. Bilerek tutar ve telefon taşımaz: makbuzu kesen stok
 * çıkış rolü bunları görmemeli.
 *
 * @param blockReason bağlanamıyorsa kullanıcıya gösterilecek neden, bağlanabiliyorsa {@code null}
 */
public record OrderLinkSuggestionDto(Long orderId, String orderNumber, String customerName, OrderStatus status,
                                     boolean phoneMatches, boolean linkable, String blockReason,
                                     List<Line> lines) {

    /**
     * Bir ürünün bir depodaki kalan adedi; ürün iki depodan ayrıldıysa iki satır olur.
     *
     * @param deductedByOrder kalan adedin, siparişin kendi tesliminde stoktan zaten düşmüş kısmı. Gerisi
     *                        hâlâ ayrılmış durur: malı geri gelip yeniden ayrılmış siparişte ikisi birden olur
     */
    public record Line(Long productId, String productName, int remaining, String warehouseName,
                       int deductedByOrder) {}
}
