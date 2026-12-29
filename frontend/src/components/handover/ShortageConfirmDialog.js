import React, { useRef, useState } from 'react';
import StockReservationBreakdown from '../StockReservationBreakdown';
import useDialogFocus from '../../hooks/useDialogFocus';
import { ordersHolding, unitsHeld, unitsHeldElsewhere } from '../../utils/handover';

/**
 * Stok yetmeyen çıkışın tek onayı. Rafta duran ama başkasına ayrılmış malı, girişi unutulmuş
 * maldan ayırt ettirir: ilkinde doğru iş çoğunlukla makbuzu o siparişe bağlamaktır.
 *
 * Kaydetme sürerken açık kalır; sunucu daha büyük bir eksik bulursa aynı pencere yeni sayılarla
 * sorar.
 */
export default function ShortageConfirmDialog({
  shortages,
  onConfirm,
  onClose,
  busy = false,
  /** Ürünleri ayırmış siparişler; bağlama yapılamayan ekranlarda boş kalır. */
  suggestions = [],
  linkedOrderId = null,
  onLinkOrder,
  returnFocusRef,
}) {
  const [reservationOf, setReservationOf] = useState(null);
  const firstAsked = useRef(shortages);
  const { dialogRef, onKeyDown } = useDialogFocus({ onClose, locked: busy, returnFocusRef });

  return (
    <>
      <div
        ref={dialogRef}
        className="modal show d-block"
        role="dialog"
        aria-modal="true"
        aria-labelledby="shortage-confirm-title"
        aria-busy={busy}
        tabIndex="-1"
        style={{ backgroundColor: 'rgba(0,0,0,0.5)', zIndex: 2100 }}
        onKeyDown={onKeyDown}
      >
        <div className="modal-dialog modal-dialog-centered modal-dialog-scrollable">
          <div className="modal-content border-0 rounded-4 shadow">
            <div className="modal-header">
              <h5 className="modal-title" id="shortage-confirm-title">
                <i className="fas fa-triangle-exclamation text-warning me-2" aria-hidden="true"></i>
                Stok yetmiyor. Yine de çıkış yapılsın mı?
              </h5>
            </div>
            <div className="modal-body">
              <div role="status">
                {shortages !== firstAsked.current && (
                  <div className="alert alert-warning py-2 px-3 small">
                    Stok bu arada değişti. Yeni sayıları kontrol edin.
                  </div>
                )}
              </div>
              <ul className="list-unstyled mb-3">
                {shortages.map((shortage) => (
                  <li
                    key={shortage.stockId ?? `product-${shortage.productId}`}
                    className="border rounded-3 p-3 mb-2"
                  >
                    <div className="d-flex justify-content-between align-items-start gap-2">
                      <span className="fw-semibold text-break">{shortage.productName}</span>
                      <span className="badge bg-danger-subtle text-danger-emphasis border border-danger-subtle flex-shrink-0">
                        {shortage.shortage} eksik
                      </span>
                    </div>
                    <div className="small text-muted">
                      kullanılabilir {shortage.available}, çıkan {shortage.requested}
                    </div>
                    <HeldGoods
                      shortage={shortage}
                      orders={ordersHolding(shortage, suggestions).filter(
                        (order) => order.orderId !== linkedOrderId
                      )}
                      onLinkOrder={linkedOrderId == null ? onLinkOrder : undefined}
                      onShowReservations={() => setReservationOf(shortage)}
                      busy={busy}
                    />
                  </li>
                ))}
              </ul>
              <p className="small text-muted mb-0">
                Mal elinizde ve şimdi çıkıyorsa girişi unutulmuş olabilir.
              </p>
            </div>
            <div className="modal-footer">
              <button type="button" className="btn btn-light" onClick={onClose} disabled={busy}>
                Geri dön
              </button>
              <button type="button" className="btn btn-danger" onClick={onConfirm} disabled={busy}>
                {busy && <i className="fas fa-spinner fa-spin me-2" aria-hidden="true"></i>}
                Eksiğe düşerek kaydet
              </button>
            </div>
          </div>
        </div>
      </div>
      {reservationOf && (
        <StockReservationBreakdown
          stockId={reservationOf.stockId}
          productName={reservationOf.productName}
          warehouseName={reservationOf.warehouseName}
          onClose={() => setReservationOf(null)}
        />
      )}
    </>
  );
}

/** Rafta olup bu çıkışın alamadığı mal ve onu kimin tuttuğu. */
function HeldGoods({ shortage, orders, onLinkOrder, onShowReservations, busy }) {
  const held = unitsHeld(shortage);
  if (held === 0) return null;
  const onShelf =
    held === shortage.onShelf
      ? `Rafta ${held} adet var`
      : `Rafta ${shortage.onShelf} adet var, ${held} adedi ayrılmış`;

  const elsewhere = unitsHeldElsewhere(shortage, orders);
  const breakdownButton = shortage.stockId != null && (
    <button
      type="button"
      className="btn btn-link btn-sm p-0 align-baseline"
      onClick={onShowReservations}
      disabled={busy}
    >
      Rezerveyi kim tutuyor?
    </button>
  );

  if (orders.length === 0) {
    return (
      <div className="small mt-2">
        {onShelf}
        {held === shortage.onShelf && ' ama ayrılmış'}. {breakdownButton}
      </div>
    );
  }
  return (
    <div className="small mt-2">
      {onShelf}:{' '}
      {orders.map((order) => (
        <div key={order.orderId} className={orders.length > 1 ? 'mt-1' : 'd-inline'}>
          <span className="text-break">
            {order.orderNumber}, {order.customerName} için {order.units} adet ayrılmış.
          </span>
          {order.blockReason && (
            <span className="d-block text-danger-emphasis fw-semibold">{order.blockReason}</span>
          )}
          {onLinkOrder && order.linkable && (
            <button
              type="button"
              className="btn btn-sm btn-outline-primary d-block mt-1"
              aria-label={`Bu siparişe bağla: ${order.orderNumber}`}
              onClick={() => onLinkOrder(order.orderId)}
              disabled={busy}
            >
              Bu siparişe bağla
            </button>
          )}
        </div>
      ))}
      {elsewhere > 0 && (
        <div className="mt-1">
          {elsewhere} adet daha ayrılmış. {breakdownButton}
        </div>
      )}
    </div>
  );
}
