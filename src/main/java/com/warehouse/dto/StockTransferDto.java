package com.warehouse.dto;

import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferType;
import com.warehouse.enums.TransferApprovalStatus;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class StockTransferDto {
    private Long id;
    private SimpleWarehouseDto sourceWarehouse;
    private SimpleWarehouseDto destinationWarehouse;
    private SimpleProductDto product;
    private Integer quantity;
    private String driverName;
    private String driverTcId;
    private String driverPhone;
    private String vehiclePlate;
    /** Goods are out, carrier not recorded yet — the list renders a badge off this. */
    private boolean carrierPending;
    /** Sum of everything that came back; drives the "kısmen iade / iade edildi" badge. */
    private Integer returnedQuantity;
    private String handoverToName;
    private String handoverToPhone;
    private String handedOverBy;
    private TransferStatus status;
    private TransferType transferType;
    private LocalDateTime transferDate;
    /**
     * Planlanan teslim tarihi; boşsa sevkiyat klasik akışta (mal çıkışta teslim edildi).
     * Liste ekranı "Planlandı" rozetini ve gecikmiş uyarısını bunun üzerinden kuruyor.
     */
    private LocalDateTime scheduledDeliveryAt;
    private LocalDateTime completedDate;
    private LocalDateTime cancelledDate;
    private String notes;
    private String cancellationReason;
    private String customerFullName;
    private String customerPhone;
    private String customerAddress;
    private Long orderId;
    private String orderNumber;
    /** Elle yazılmış fişin numarası; elle fiş yoksa boş. */
    private String paperSlipNo;
    private Long customerId;
    private LinkedCustomerDto linkedCustomer;
    private String completionNote;
    private String createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer totalQuantity;
    private Integer uniqueProductCount;
    private List<TransferItemDto> items;
    private TransferApprovalStatus approvalStatus;
    private String approvalRequestedBy;
    private LocalDateTime approvalRequestedAt;
    private String approvalDecisionBy;
    private LocalDateTime approvalDecisionAt;
    private String approvalNote;
    private boolean deleteRequest;

    /** Populated only when the delivery is matched to an e-commerce customer. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LinkedCustomerDto {
        private Long id;
        private String firstName;
        private String lastName;
        private String email;
        private String phone;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SimpleWarehouseDto {
        private Long id;
        private String name;
        private String location;
        private String warehouseType;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SimpleProductDto {
        private Long id;
        private String name;
        private String sku;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TransferItemDto {
        private Long id;
        private Long stockId;
        private SimpleProductDto product;
        private Integer quantity;
        /** Already returned against this line — the return form caps its input on it. */
        private Integer returnedQuantity;
        /** Adedin bağlı siparişin payından karşılanan kısmı. */
        private int orderQuantity;
        /** {@link #orderQuantity} adedinin, siparişin kendi tesliminde stoktan düşmüş kısmı. */
        private int deductedByOrder;
        /** Adedin, kullanıcının seçimiyle stoktan düşülmeden yalnızca makbuza yazılan kısmı. */
        private int untouchedQuantity;
        private String customerName;
        private String customerPhone;
    }
}

