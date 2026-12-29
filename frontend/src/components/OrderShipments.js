import React from 'react';
import { Link } from 'react-router-dom';

/** Planlı makbuzun malı hâlâ depodadır; kaydı IN_TRANSIT olsa da "Yolda" yazılmaz. */
const PLANNED = { label: 'Planlandı', color: 'warning' };
const STATUS = {
  PENDING: { label: 'Bekliyor', color: 'warning' },
  IN_TRANSIT: { label: 'Yolda', color: 'info' },
  COMPLETED: { label: 'Teslim Edildi', color: 'success' },
  CANCELLED: { label: 'İptal', color: 'danger' },
};

const plannedAt = (transfer) => (transfer.status === 'IN_TRANSIT' ? transfer.scheduledDeliveryAt : null);

const statusOf = (transfer) =>
  plannedAt(transfer) ? PLANNED : STATUS[transfer.status] || { label: transfer.status, color: 'secondary' };

const formatPlan = (value) =>
  new Date(value).toLocaleString('tr-TR', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });

/** Yolda ya da çıkmış, malı tümüyle geri dönmemiş sevkiyat; sunucudaki LinkedOrderProgressService ile aynı. */
export const isLiveShipment = ({ status, quantity, returnedQuantity }) =>
  (status === 'IN_TRANSIT' || status === 'COMPLETED') &&
  !(returnedQuantity > 0 && returnedQuantity >= quantity);

/** Sevkiyatın soru metnindeki adı: "Transfer #12 (Planlandı, 05.01.2027 14:30)". */
export const shipmentName = (transfer) => {
  const plan = plannedAt(transfer);
  return `Transfer #${transfer.id} (${statusOf(transfer).label}${plan ? `, ${formatPlan(plan)}` : ''})`;
};

/** Siparişe bağlı sevkiyatlar; teslimat yöntemine bakmaz, makbuz her siparişe bağlanabilir. */
export default function OrderShipments({ transfers }) {
  return (
    <div className="d-flex flex-column gap-2 mb-3">
      {transfers.map((transfer) => {
        const status = statusOf(transfer);
        const plan = plannedAt(transfer);
        const carrier = [transfer.driverName, transfer.vehiclePlate].filter(Boolean).join(' · ');
        return (
          <div
            key={transfer.id}
            className="border rounded p-2 d-flex justify-content-between align-items-start gap-2"
          >
            <div className="min-w-0">
              <div className="fw-medium">
                Transfer #{transfer.id}
                <span className={`badge ms-2 bg-${status.color}`}>{status.label}</span>
              </div>
              {plan && <div className="text-muted">Teslim tarihi: {formatPlan(plan)}</div>}
              {carrier && <div className="text-muted">{carrier}</div>}
              <div className="text-muted">
                {transfer.sourceWarehouse?.name || '—'} → {transfer.customerFullName || 'Müşteri'}
              </div>
            </div>
            <Link
              to={`/stock?transferId=${transfer.id}`}
              className="btn btn-sm btn-outline-secondary flex-shrink-0"
              title="Transfer ekranında aç"
              aria-label={`Transfer #${transfer.id} kaydını aç`}
            >
              <i className="fas fa-arrow-up-right-from-square" aria-hidden="true" />
            </Link>
          </div>
        );
      })}
    </div>
  );
}
