package com.warehouse.service;

import com.warehouse.constants.BusinessMessages;
import com.warehouse.dto.SlipCorrectionDto;
import com.warehouse.entity.DeliveryReceipt;
import com.warehouse.entity.StockTransfer;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.AuditLogRepository;
import com.warehouse.repository.DeliveryReceiptRepository;
import com.warehouse.repository.StockTransferRepository;
import com.warehouse.util.TurkishText;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;

/**
 * Sonradan girilen elle fişin denetimleri. Aynı fiş iki kez girilirse ya da fiş girilene kadar stok
 * elle düzeltilmişse aynı mal stoktan iki kez düşer.
 */
@Service
public class PaperSlipService {

    /** V122'deki kısmi indeks; aynı anda gelen iki kayıttan birini o durdurur. */
    private static final String UNIQUE_INDEX = "uq_stock_transfers_paper_slip";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final StockTransferRepository transferRepository;
    private final DeliveryReceiptRepository receiptRepository;
    private final AuditLogRepository auditLogRepository;

    public PaperSlipService(StockTransferRepository transferRepository,
                            DeliveryReceiptRepository receiptRepository,
                            AuditLogRepository auditLogRepository) {
        this.transferRepository = transferRepository;
        this.receiptRepository = receiptRepository;
        this.auditLogRepository = auditLogRepository;
    }

    /**
     * Fişin karşılaştırma anahtarı: "Ş-12" ve "ş 12" aynıdır, "12" ve "012" ondan da birbirinden de
     * ayrıdır. Anahtar yazılandan uzun olamaz, aynı uzunluktaki sütuna sığar.
     */
    public static String keyOf(String raw) {
        String key = TurkishText.normalizeCompact(raw);
        if (key.isEmpty()) {
            throw new WarehouseManagementException(ErrorCode.VALIDATION_ERROR, BusinessMessages.SLIP_NUMBER_EMPTY);
        }
        return key;
    }

    /**
     * @param excludingTransferId düzeltilen sevkiyat; kendi numarası çakışma sayılmaz. Yeni kayıtta {@code null}
     */
    @Transactional(readOnly = true)
    public void requireUnused(Long warehouseId, String slipNo, Long excludingTransferId) {
        transferRepository.findLiveByPaperSlip(warehouseId, keyOf(slipNo)).stream()
                .filter(transfer -> !transfer.getId().equals(excludingTransferId))
                .findFirst()
                .ifPresent(first -> {
                    throw new WarehouseManagementException(ErrorCode.PAPER_SLIP_ALREADY_ENTERED,
                            String.format(BusinessMessages.SLIP_ALREADY_ENTERED, slipNo.trim(), receiptNoOf(first),
                                    first.getTransferDate().format(DATE), first.getCustomerFullName()));
                });
    }

    /**
     * Kaydı fiş indeksi mi durdurdu? Hata metnine bakılır, çünkü indeksin adı orada veritabanının
     * dilinden bağımsız olarak geçer.
     */
    public static boolean isDuplicateSlip(DataIntegrityViolationException e) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains(UNIQUE_INDEX);
    }

    /**
     * Mal çıktıktan sonra bu depoda ürünlerin stoğuna elle yapılan düzeltmeler, eskiden yeniye. Mal
     * girişi, sevkiyat, iade ve sipariş hareketi düzeltme değildir.
     */
    @Transactional(readOnly = true)
    public List<SlipCorrectionDto> correctionsAfter(Long warehouseId, LocalDateTime handedOverAt,
                                                    Collection<Long> productIds) {
        if (productIds.isEmpty()) return List.of();
        return auditLogRepository.findStockCorrections(warehouseId, productIds, handedOverAt).stream()
                .map(log -> new SlipCorrectionDto(log.getProductId(), log.getCreatedAt(), log.getUsername(),
                        log.getOldQuantity(), log.getNewQuantity(), log.getQuantity()))
                .toList();
    }

    private String receiptNoOf(StockTransfer transfer) {
        return receiptRepository.findByTransferId(transfer.getId())
                .map(DeliveryReceipt::getReceiptNo)
                .orElse("#" + transfer.getId());
    }
}
