package com.warehouse.constants;

/**
 * Semantic keys/titles for notifications to avoid hard-coded strings.
 */
public final class NotificationMessages {

    private NotificationMessages() {}

    public static final String STOCK_CREATED_TITLE = "Stok oluşturuldu";
    public static final String STOCK_UPDATED_TITLE = "Stok güncellendi";
    public static final String STOCK_INCREASED_TITLE = "Stok artırıldı";
    public static final String STOCK_DECREASED_TITLE = "Stok azaltıldı";
    public static final String STOCK_RESERVED_TITLE = "Stok rezerve edildi";
    public static final String RESERVATION_RELEASED_TITLE = "Rezervasyon bırakıldı";
    public static final String STOCK_DELETED_TITLE = "Stok silindi";
    public static final String STOCK_BELOW_ZERO_TITLE = "Stok Eksiye Düştü";

    public static final String TRANSFER_CREATED_TITLE = "Transfer oluşturuldu";
    public static final String TRANSFER_STARTED_TITLE = "Transfer yola çıkarıldı";
    public static final String TRANSFER_COMPLETED_TITLE = "Transfer tamamlandı";
    public static final String TRANSFER_CANCELLED_TITLE = "Transfer iptal edildi";
    public static final String TRANSFER_UPDATED_TITLE = "Transfer güncellendi";
    public static final String TRANSFER_DELETED_TITLE = "Transfer silindi";
    public static final String TRANSFER_ADMIN_ALERT_TITLE = "Personel Transfer İşlemi";
    public static final String TRANSFER_START_APPROVAL_REQUEST_TITLE = "Transfer Başlatma Onayı";
    public static final String TRANSFER_START_APPROVED_TITLE = "Transfer Başlatma Onayı Alındı";
    public static final String TRANSFER_START_REJECTED_TITLE = "Transfer Başlatma Onayı Reddedildi";
    public static final String TRANSFER_APPROVAL_REQUESTED_TITLE = "Transfer Onay Talebi";
    public static final String TRANSFER_APPROVAL_APPROVED_TITLE = "Transfer Onaylandı";
    public static final String TRANSFER_APPROVAL_REJECTED_TITLE = "Transfer Reddedildi";
    public static final String TRANSFER_DELETE_REQUEST_TITLE = "Transfer Silme Talebi";

    // Planlı (ileri tarihli) teslimat
    public static final String DELIVERY_SCHEDULED_TITLE = "Planlı Teslimat Oluşturuldu";
    public static final String DELIVERY_RESCHEDULED_TITLE = "Teslim Tarihi Değişti";
    public static final String DELIVERY_REMINDER_TITLE = "Teslimat Hatırlatması";
    public static final String DELIVERY_OVERDUE_TITLE = "Gecikmiş Teslimat";
    public static final String DELIVERY_COMPLETED_TITLE = "Planlı Teslimat Tamamlandı";

    // Stock request notifications
    public static final String STOCK_REQUEST_CREATED_TITLE = "Yeni Stok Talebi";
    public static final String STOCK_REQUEST_APPROVED_TITLE = "Stok Talebi Onaylandı";
    public static final String STOCK_REQUEST_REJECTED_TITLE = "Stok Talebi Reddedildi";
}


