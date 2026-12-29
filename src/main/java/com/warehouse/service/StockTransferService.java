package com.warehouse.service;

import com.warehouse.dto.AcknowledgedShortage;
import com.warehouse.dto.BulkDeleteResponse;
import com.warehouse.dto.CarrierAssignmentRequest;
import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.dto.TransferReturnDto;
import com.warehouse.dto.TransferReturnRequest;
import com.warehouse.dto.StockTransferFilter;
import com.warehouse.dto.StockTransferSummary;
import com.warehouse.dto.StockTransferDeletionResult;
import com.warehouse.entity.StockTransfer;
import com.warehouse.enums.TransferStatus;
import com.warehouse.enums.TransferApprovalStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Service interface for managing stock transfers.
 */
public interface StockTransferService {

    List<StockTransfer> getAllTransfers();

    Page<StockTransfer> getTransfersPaged(StockTransferFilter filter, Pageable pageable);

    Optional<StockTransfer> getTransferById(Long id);

    StockTransfer getTransferByIdOrThrow(Long id);

    List<StockTransfer> getTransfersByWarehouse(Long warehouseId, int limit);

    List<StockTransfer> getTransfersByProduct(Long productId);

    List<StockTransfer> getTransfersByStatus(TransferStatus status);

    List<StockTransfer> getTransfersForCurrentUser();

    Page<StockTransfer> getTransfersForCurrentUserPaged(StockTransferFilter filter, Pageable pageable);

    StockTransferSummary getTransferSummary(StockTransferFilter filter, boolean currentUserOnly);

    StockTransfer createTransfer(StockTransfer transfer);

    /**
     * Records goods leaving the warehouse into a service company's hands, before the driver
     * who will carry them onward is known.
     *
     * <p>Creates the shipment and completes it in one step, because that is what physically
     * happened: the goods are gone. Stock is deducted through the ordinary completion path,
     * so a depot exit and a normal delivery are indistinguishable in the ledger — which is
     * the point. The carrier fields stay empty and {@code carrierPending} is set until
     * {@link #assignCarrier} fills them in.</p>
     *
     * <p>With {@code scheduledDeliveryAt} set the shipment is planned rather than completed:
     * the goods are reserved and stay on the shelf, and the deduction waits for
     * {@link #completeTransfer}. Same row, same ledger, same receipt — only the moment the
     * stock moves differs, which is what keeps a planned exit from becoming a second way
     * for goods to leave the books.</p>
     */
    StockTransfer createServiceHandover(ServiceHandoverRequest request);

    /**
     * Moves a planned delivery to another date.
     *
     * <p>Deliveries slip, and the alternative — cancel and re-issue — would mint a second
     * receipt number for goods the customer already holds paperwork for. Rescheduling keeps
     * the shipment, the reservation and the receipt identity; only the date and the
     * reminder stages reset, so the new date gets its own "yarın teslim" warning.</p>
     */
    StockTransfer rescheduleDelivery(Long transferId, LocalDateTime scheduledDeliveryAt, String reason);

    /**
     * Fills in the carrier of a shipment that went out on a depot exit receipt.
     *
     * <p>Deliberately does not touch stock: the goods left when the receipt was issued, and
     * naming the driver afterwards is not a second departure. It also leaves any printed
     * receipt alone — the signed page says no carrier was known, and that was true.
     * Reprinting is a separate, explicit action.</p>
     */
    StockTransfer assignCarrier(Long transferId, CarrierAssignmentRequest request);

    /**
     * Corrects the source warehouse, line items and paper slip number of a depot exit after the fact.
     *
     * <p>Only the difference moves: a line that went from 5 to 3 puts 2 back on its stock
     * row, a new line comes off its row, and a warehouse change returns everything to the old
     * depot and takes it from the new one. A completed exit adjusts on-hand quantities; a
     * planned one still sitting in reservation adjusts the reservation instead. Shipments with
     * returns, cancelled ones, and planned ones tied to an order are refused — in each of
     * those the difference cannot be stated without rewriting someone else's bookkeeping.</p>
     *
     * <p>When only the slip number changes, no stock moves and nothing on the lines is recomputed.</p>
     *
     * <p>Does not touch the receipt; the caller refreshes it in the same transaction.</p>
     */
    StockTransfer updateHandoverContents(Long transferId,
                                         com.warehouse.dto.HandoverContentsUpdateRequest request);

    /**
     * Records goods from a completed shipment arriving back at the warehouse.
     *
     * <p>Does not undo the shipment. The goods left — that is history, the signed receipt says
     * so, and the transfer stays COMPLETED. A return is a separate event written on top of it,
     * and there can be several: a failed delivery comes back a piece at a time.</p>
     *
     * <p>Returned quantities go back onto the stock rows they left from, damaged or not.
     * Whether to then write them off is a separate, deliberate stock removal; withholding the
     * restock here would leave goods on the floor that the system says do not exist.</p>
     */
    TransferReturnDto recordReturn(Long transferId, TransferReturnRequest request);

    /** Return history of one shipment, newest first. */
    List<TransferReturnDto> getReturns(Long transferId);

    StockTransfer startTransfer(Long transferId);

    StockTransfer completeTransfer(Long transferId, String completionNote);

    /**
     * Planlı teslimatı kapatır. {@link #completeTransfer} ile aynı düşüm; farkı, yetmeyen stoğun
     * kullanıcı onayıyla eksiye düşebilmesidir.
     *
     * @param acknowledged uyarıda onaylanan eksikler; hiç onay yoksa boş ya da {@code null}
     */
    StockTransfer completeScheduledDelivery(Long transferId, String completionNote,
                                            List<AcknowledgedShortage> acknowledged);

    StockTransfer cancelTransfer(Long transferId, String cancellationReason);

    StockTransfer updateTransfer(Long transferId, StockTransfer updatedTransfer);

    /**
     * Matches (or clears, when {@code customerId} is null) the e-commerce customer record of a
     * customer delivery. Can be done long after the shipment was created.
     */
    StockTransfer linkCustomer(Long transferId, Long customerId);

    /** Distinct customers from past customer deliveries, for the new-transfer picker. */
    java.util.List<java.util.Map<String, Object>> findRecentCustomers(String query);

    StockTransferDeletionResult deleteTransfer(Long transferId, String adminSecurityCode);

    BulkDeleteResponse deleteTransfers(List<Long> transferIds);

    List<StockTransfer> getTransferApprovals(TransferApprovalStatus status);

    long countTransferApprovals(TransferApprovalStatus status);

    StockTransfer approveTransferStart(Long transferId, String approvalNote, String adminSecurityCode);

    StockTransfer rejectTransferStart(Long transferId, String rejectionReason);

    List<StockTransfer> getTransferRequestsForCurrentUser();
}
