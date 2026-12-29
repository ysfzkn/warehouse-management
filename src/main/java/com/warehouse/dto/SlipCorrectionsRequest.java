package com.warehouse.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/** Elle fiş formunun sorusu: fişin tarihinden sonra bu ürünlerin stoğu elle düzeltilmiş mi? */
@Data
public class SlipCorrectionsRequest {

    @NotNull(message = "Çıkış deposu zorunludur")
    private Long warehouseId;

    @NotNull(message = "Elle fişin çıkış tarihini girin")
    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
    private LocalDateTime handedOverAt;

    @NotEmpty(message = "En az bir ürün seçmelisiniz")
    @Size(max = 500, message = "En fazla 500 ürünün düzeltmesi aranabilir")
    private List<Long> productIds;
}
