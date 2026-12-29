import React from 'react';

const describeLine = (line) =>
  `${line.productName}, ${line.remaining} adet${line.warehouseName ? ` (${line.warehouseName})` : ''}`;

/**
 * Makbuzdaki ürünleri ayırmış siparişler. Hazır seçim yapılmaz: yanlış siparişe bağlanan makbuz
 * ancak iade kaydıyla düzeltilir.
 *
 * Öneriler yüklenemese de "Siparişe bağlama" seçilebilir; yoksa sunucu karar isteyince form
 * kilitlenirdi.
 */
export default function OrderLinkPicker({
  suggestions,
  selection,
  onSelect,
  onRetry,
  loading = false,
  error = false,
  required = false,
  selectionDropped = false,
  /** Karar verilmeden kaydedilmeye çalışıldı. */
  invalid = false,
  /** Elle fişte teslim edilmiş siparişler de listelenir. */
  includesDelivered = false,
}) {
  const hasChoices = suggestions.length > 0 || error || required;

  return (
    <fieldset className="mt-4" aria-busy={loading}>
      <legend className="text-uppercase text-muted small fw-bold mb-2 float-none">
        {includesDelivered ? 'Bu ürünlerin siparişleri' : 'Bu ürünleri ayırmış siparişler'}
        {required && (
          <span className="text-danger" title="Seçim zorunlu">
            {' '}
            *
          </span>
        )}
        {loading && (
          <span className="spinner-border spinner-border-sm ms-2" role="status">
            <span className="visually-hidden">Siparişler aranıyor…</span>
          </span>
        )}
      </legend>

      {error && (
        <div
          role="alert"
          className="alert alert-warning py-2 px-3 small d-flex align-items-center justify-content-between gap-2 mb-2"
        >
          <span>
            <i className="fas fa-triangle-exclamation me-1" aria-hidden="true"></i>
            Siparişler yüklenemedi. Müşterinin siparişi varsa bağlamadan kaydetmeyin.
          </span>
          <button
            type="button"
            className="btn btn-sm btn-outline-secondary flex-shrink-0"
            onClick={onRetry}
            disabled={loading}
          >
            Yeniden dene
          </button>
        </div>
      )}

      {selectionDropped && (
        <div className="alert alert-warning py-2 px-3 small mb-2" role="status">
          Seçtiğiniz sipariş artık bu makbuza uymuyor. Yeniden seçin.
        </div>
      )}

      {hasChoices ? (
        <div
          className={`list-group ${invalid ? 'border border-danger' : ''}`}
          style={{ maxHeight: 360, overflowY: 'auto' }}
        >
          {suggestions.map((suggestion) => {
            const id = `order-link-${suggestion.orderId}`;
            return (
              <label
                key={suggestion.orderId}
                htmlFor={id}
                className={`list-group-item d-flex gap-2 ${suggestion.linkable ? '' : 'bg-light text-muted'}`}
              >
                <input
                  id={id}
                  type="radio"
                  name="orderLink"
                  className="form-check-input flex-shrink-0 mt-1"
                  checked={selection?.orderId === suggestion.orderId}
                  disabled={!suggestion.linkable}
                  onChange={() => onSelect({ orderId: suggestion.orderId })}
                />
                <span className="flex-grow-1 small" style={{ minWidth: 0 }}>
                  <span className="d-flex flex-wrap align-items-center gap-2">
                    <span className="fw-semibold text-break">{suggestion.orderNumber}</span>
                    <span>{suggestion.customerName}</span>
                    {suggestion.phoneMatches && (
                      <span
                        className="badge bg-success-subtle text-success-emphasis border border-success-subtle"
                        style={{ fontSize: 'var(--text-xs)' }}
                      >
                        telefon eşleşiyor
                      </span>
                    )}
                    {suggestion.status === 'DELIVERED' && (
                      <span
                        className="badge bg-secondary-subtle text-secondary-emphasis border border-secondary-subtle"
                        style={{ fontSize: 'var(--text-xs)' }}
                      >
                        teslim edilmiş
                      </span>
                    )}
                  </span>
                  {suggestion.lines.map((line) => (
                    <span key={`${line.productId}-${line.warehouseName}`} className="d-block text-muted">
                      {describeLine(line)}
                    </span>
                  ))}
                  {suggestion.blockReason && (
                    <span className="d-block text-danger-emphasis fw-semibold">{suggestion.blockReason}</span>
                  )}
                </span>
              </label>
            );
          })}
          <label htmlFor="order-link-none" className="list-group-item d-flex gap-2">
            <input
              id="order-link-none"
              type="radio"
              name="orderLink"
              className="form-check-input flex-shrink-0 mt-1"
              checked={Boolean(selection?.declined)}
              onChange={() => onSelect({ declined: true })}
            />
            <span className="small">Siparişe bağlama</span>
          </label>
        </div>
      ) : (
        !loading && (
          <div className="small text-muted">
            {includesDelivered
              ? 'Bu ürünler için açık ya da teslim edilmiş sipariş yok.'
              : 'Bu ürünleri ayırmış açık sipariş yok.'}
          </div>
        )
      )}

      {invalid && (
        <div className="text-danger small mt-1" role="alert">
          Siparişi seçin ya da &quot;Siparişe bağlama&quot; seçeneğini işaretleyin.
        </div>
      )}
    </fieldset>
  );
}
