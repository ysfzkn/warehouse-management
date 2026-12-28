import React, { useCallback, useEffect, useRef, useState } from 'react';
import axios from 'axios';
import EmptyState from './EmptyState';
import ErrorState from './ErrorState';

const SOURCE_LABELS = {
  ORDER: 'Sipariş',
  SCHEDULED: 'İleri tarihli çıkış',
  IN_TRANSIT: 'Yoldaki transfer',
};

/**
 * Bir stok satırının rezervesini kimin tuttuğu, kendi penceresinde.
 *
 * Yalnızca okur ve hiçbir listeyi yenilemez: Stok sayfasının yenilemesi açık pencereleri söküyor,
 * altta doldurulan makbuz formu kaybolurdu.
 */
export default function StockReservationBreakdown({ stockId, productName, warehouseName, onClose }) {
  const [breakdown, setBreakdown] = useState(null);
  const [error, setError] = useState('');
  const dialogRef = useRef(null);

  const load = useCallback(async () => {
    setError('');
    setBreakdown(null);
    try {
      const res = await axios.get(`/api/stocks/${stockId}/reservations`);
      setBreakdown(res.data);
    } catch (e) {
      setError(e?.response?.data?.message || 'Rezerve dökümü yüklenemedi.');
    }
  }, [stockId]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    const opener = document.activeElement;
    dialogRef.current?.focus();
    return () => opener?.focus?.();
  }, []);

  const handleKeyDown = (event) => {
    if (event.key === 'Escape') {
      event.stopPropagation();
      onClose();
      return;
    }
    if (event.key !== 'Tab') return;
    // Odak alttaki forma kaçmasın.
    const buttons = [...dialogRef.current.querySelectorAll('button')];
    const edge = event.shiftKey ? buttons[0] : buttons[buttons.length - 1];
    if (document.activeElement === edge || document.activeElement === dialogRef.current) {
      event.preventDefault();
      (event.shiftKey ? buttons[buttons.length - 1] : buttons[0]).focus();
    }
  };

  return (
    <div
      ref={dialogRef}
      className="modal show d-block"
      role="dialog"
      aria-modal="true"
      aria-labelledby="reservation-breakdown-title"
      tabIndex="-1"
      style={{ backgroundColor: 'rgba(0,0,0,0.5)', zIndex: 2100 }}
      onKeyDown={handleKeyDown}
    >
      <div className="modal-dialog modal-dialog-centered modal-dialog-scrollable">
        <div className="modal-content border-0 rounded-4 shadow">
          <div className="modal-header">
            <div>
              <h5 className="modal-title mb-0" id="reservation-breakdown-title">
                Rezerveyi kim tutuyor?
              </h5>
              <small className="text-muted">{[productName, warehouseName].filter(Boolean).join(' · ')}</small>
            </div>
            <button type="button" className="btn-close" aria-label="Kapat" onClick={onClose}></button>
          </div>
          <div className="modal-body">
            <BreakdownBody breakdown={breakdown} error={error} onRetry={load} />
          </div>
        </div>
      </div>
    </div>
  );
}

function BreakdownBody({ breakdown, error, onRetry }) {
  if (error) return <ErrorState compact title="Döküm yüklenemedi" description={error} onRetry={onRetry} />;
  if (!breakdown) {
    return (
      <div className="text-center py-4 text-muted" role="status">
        <span className="spinner-border spinner-border-sm me-2"></span>
        Yükleniyor…
      </div>
    );
  }
  const { lines, reserved, unexplained } = breakdown;
  if (lines.length === 0 && unexplained === 0) {
    return <EmptyState compact icon="fas fa-lock-open" title="Bu üründe rezerve yok" />;
  }
  return (
    <div className="table-responsive">
      <table className="table table-sm align-middle mb-0 small">
        <thead className="table-light">
          <tr>
            <th scope="col">Kaynak</th>
            <th scope="col">Müşteri</th>
            <th scope="col" className="text-center">
              Adet
            </th>
          </tr>
        </thead>
        <tbody>
          {lines.map((line) => (
            <tr key={`${line.source}-${line.reference}`}>
              <td>
                <div className="text-muted">{SOURCE_LABELS[line.source] || line.source}</div>{' '}
                <div className="fw-semibold text-break">{line.reference}</div>
              </td>
              <td>{line.customerName || '—'}</td>
              <td className="text-center">{line.quantity}</td>
            </tr>
          ))}
          {unexplained > 0 && (
            <tr className="table-warning">
              <td colSpan="2">
                <div className="fw-semibold">Kaynağı bulunamadı</div>{' '}
                <div>Bu adedi tutan açık sipariş ya da sevkiyat yok. Yöneticiye bildirin.</div>
              </td>
              <td className="text-center">{unexplained}</td>
            </tr>
          )}
        </tbody>
        <tfoot className="table-light">
          <tr>
            <th scope="row" colSpan="2" className="text-end">
              Rezerve
            </th>
            <th className="text-center">{reserved}</th>
          </tr>
        </tfoot>
      </table>
    </div>
  );
}
