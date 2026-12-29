import React from 'react';
import EmptyState from './EmptyState';
import ErrorState from './ErrorState';
import PaginationControls from './PaginationControls';
import { SOURCE_LABELS } from './StockReservationBreakdown';
import { formatIsoDateTr, todayIsoDate } from '../utils/date';

const VIEWS = {
  supply: {
    description: 'Söz verilmiş ama rafta olmayan mallar. En yakın teslim tarihi üsttedir.',
    empty: 'Tedarik edilecek ürün yok',
    emptyDescription: 'Ayrılan bütün mallar rafta var.',
  },
  negative: {
    description: 'Bu mallar çıkmış ama girişi ya da sayımı eksik. Önce giriş fişini kontrol edin.',
    empty: 'Eksi stokta ürün yok',
    emptyDescription: 'Hiçbir stok kaydı 0’ın altında değil.',
  },
};

/**
 * Stok sayfasının iki eksik listesinden biri: `supply` tedarik edilecek, `negative` kaydı eksiye
 * düşmüş mal. Verisini almaz ve yenilemez; sayfa `useStockShortages` ile verir.
 *
 * `onAddStock` ve `onShowMovements` yalnızca yetkisi olana verilir.
 */
export default function StockShortagePanel({
  view,
  list,
  onPageChange,
  onRetry,
  onOpenShipment,
  onAddStock,
  onShowMovements,
}) {
  return (
    <section className="card" aria-busy={list.loading}>
      <div className="card-body">
        <p className="text-muted small mb-3">
          {VIEWS[view].description} Bütün depolar gösterilir, stok filtreleri uygulanmaz.
        </p>
        <PanelBody
          view={view}
          list={list}
          onRetry={onRetry}
          renderRow={(row) =>
            view === 'supply' ? (
              <SupplyRow key={row.stockId} row={row} />
            ) : (
              <NegativeRow
                key={row.stockId}
                row={row}
                onOpenShipment={onOpenShipment}
                onAddStock={onAddStock}
                onShowMovements={onShowMovements}
              />
            )
          }
        />
        {!list.error && list.total > 0 && (
          <div className="d-flex justify-content-between align-items-center mt-3 flex-wrap gap-2">
            <small className="text-muted">
              {`Gösterilen kayıt: ${list.items.length}/${list.total.toLocaleString('tr-TR')}`}
            </small>
            <PaginationControls page={list.page} totalPages={list.totalPages} onPageChange={onPageChange} />
          </div>
        )}
      </div>
    </section>
  );
}

function PanelBody({ view, list, onRetry, renderRow }) {
  if (list.error)
    return <ErrorState compact title="Liste yüklenemedi" description={list.error} onRetry={onRetry} />;
  if (list.items.length > 0)
    return <ul className="list-group list-group-flush">{list.items.map(renderRow)}</ul>;
  if (list.loading) {
    return (
      <div className="text-center py-4 text-muted" role="status">
        <span className="spinner-border spinner-border-sm me-2"></span>
        Yükleniyor…
      </div>
    );
  }
  return (
    <EmptyState
      compact
      icon="fas fa-check-circle"
      title={VIEWS[view].empty}
      description={VIEWS[view].emptyDescription}
    />
  );
}

function ProductCell({ row }) {
  return (
    <div className="col-8 col-lg-4">
      <div className="fw-semibold text-break">{row.product.name}</div>
      <div className="small text-muted text-break">
        {[row.warehouse.name, row.product.sku].filter(Boolean).join(' · ')}
      </div>
    </div>
  );
}

function MissingCell({ missing }) {
  return (
    <div className="col-4 col-lg-2 text-end text-lg-start">
      <span className="badge text-bg-danger fs-6">{missing.toLocaleString('tr-TR')} eksik</span>
    </div>
  );
}

function SupplyRow({ row }) {
  return (
    <li className="list-group-item px-0 py-3">
      <div className="row g-2 align-items-start">
        <ProductCell row={row} />
        <MissingCell missing={row.missing} />
        <div className="col-12 col-lg-2">
          <DeliveryDate date={row.earliestDelivery} />
        </div>
        <div className="col-12 col-lg-4 small">
          {row.holders.map((holder) => (
            <div key={`${holder.source}-${holder.reference}`} className="text-break">
              {[
                `${SOURCE_LABELS[holder.source] || holder.source} ${holder.reference}`,
                holder.customerName,
                `${holder.quantity} adet`,
              ]
                .filter(Boolean)
                .join(' · ')}
            </div>
          ))}
          {row.consigned > 0 && <div>{`Emanete ayrılan: ${row.consigned} adet`}</div>}
          <UnknownHolder row={row} />
        </div>
      </div>
    </li>
  );
}

function DeliveryDate({ date }) {
  if (!date) return <span className="small text-muted">Teslim tarihi yok</span>;
  return (
    <>
      <span className="visually-hidden">En yakın teslim: </span>
      <span className="fw-semibold">{formatIsoDateTr(date)}</span>
      {date < todayIsoDate() && <span className="badge text-bg-danger ms-2">Gecikmiş</span>}
    </>
  );
}

function UnknownHolder({ row }) {
  const nobody = row.holders.length === 0;
  if (!nobody && row.unexplained === 0) return null;
  return (
    <div className="text-warning-emphasis">
      <i className="fas fa-exclamation-triangle me-1" aria-hidden="true"></i>
      <span>
        {nobody
          ? 'Kaynağı bulunamadı, rezerveyi kontrol edin'
          : `${row.unexplained} adedin kaynağı bulunamadı, rezerveyi kontrol edin`}
      </span>
    </div>
  );
}

function NegativeRow({ row, onOpenShipment, onAddStock, onShowMovements }) {
  const { stockId: id, product, warehouse, missing } = row;
  return (
    <li className="list-group-item px-0 py-3">
      <div className="row g-2 align-items-start">
        <ProductCell row={row} />
        <MissingCell missing={missing} />
        <div className="col-12 col-lg-4 small">
          {row.receipts.map((receipt) => (
            <div key={receipt.transferId} className="text-break">
              <button
                type="button"
                className="btn btn-link btn-sm p-0 align-baseline"
                onClick={() => onOpenShipment(receipt.transferId)}
              >
                {receipt.receiptNo || `Sevkiyat #${receipt.transferId}`}
              </button>{' '}
              <span className="text-muted">
                {`${formatIsoDateTr(receipt.date)} · ${receipt.quantity} eksik`}
              </span>
            </div>
          ))}
          <UncoveredUnits row={row} onShowMovements={onShowMovements} />
        </div>
        {onAddStock && (
          <div className="col-12 col-lg-2 text-lg-end">
            <button
              type="button"
              className="btn btn-sm btn-success"
              aria-label={`${product.name} için stok ekle`}
              onClick={() => onAddStock({ id, product, warehouse, quantity: -missing })}
            >
              <i className="fas fa-plus me-1" aria-hidden="true"></i>
              Stok ekle
            </button>
          </div>
        )}
      </div>
    </li>
  );
}

/**
 * Makbuzların açıklamadığı eksik: sipariş teslimi ya da makbuzdan önceki bir hareket olabilir.
 * Hareketler makbuz eksiği karşılasa da açılır; araya giren giriş ve teslimleri makbuz göstermez.
 */
function UncoveredUnits({ row, onShowMovements }) {
  const uncovered = row.missing - row.receipts.reduce((sum, receipt) => sum + receipt.quantity, 0);
  if (uncovered <= 0 && !onShowMovements) return null;
  return (
    <div>
      {uncovered > 0 && (
        <span>
          {row.receipts.length === 0 ? 'Makbuz bulunamadı.' : `${uncovered} adedin makbuzu bulunamadı.`}
        </span>
      )}{' '}
      {onShowMovements ? (
        <button
          type="button"
          className="btn btn-link btn-sm p-0 align-baseline"
          onClick={() => onShowMovements(row.stockId)}
        >
          Stok hareketleri
        </button>
      ) : (
        <span>Yöneticiye bildirin.</span>
      )}
    </div>
  );
}
