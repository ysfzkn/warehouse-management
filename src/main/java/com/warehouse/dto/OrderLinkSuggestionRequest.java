package com.warehouse.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

import java.util.List;

/**
 * Makbuz formunun sipariş önerisi isteği.
 *
 * <p>Telefon URL'de değil gövdede gelir ve {@code toString} dışında tutulur: Spring, ayrıntılı
 * günlükte istek nesnesini olduğu gibi yazar.</p>
 */
@Data
public class OrderLinkSuggestionRequest {

    @Size(max = 500, message = "En fazla 500 ürün için sipariş aranabilir")
    private List<Long> productIds;

    @ToString.Exclude
    @Size(max = 30, message = "Müşteri telefonu 30 karakteri aşamaz")
    private String customerPhone;

    /** Elle yazılmış fiş, çoktan teslim edilmiş siparişe de ait olabilir. */
    private boolean includeDelivered;

    /** Doluysa yalnızca bu sipariş döner ve ürün süzgeci uygulanmaz. */
    private Long orderId;
}
