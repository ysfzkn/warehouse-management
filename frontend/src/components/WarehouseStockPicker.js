import React, { useEffect, useMemo, useState } from 'react';
import MissingProductSearch from './handover/MissingProductSearch';
import { unopenedRow } from '../utils/handover';

/**
 * Depo stoklarından ürün seçme — arama kutusu, sonuç listesi, adet ve ekle.
 *
 * Transfer ekranındaki seçicinin davranışını taşıyor: bir açılır listede yüzlerce ürün
 * arasında kaydırmak yerine yazarak daraltmak. Depoda üç ürün de olabilir üç yüz de, ve
 * ikinci durumda `<select>` kullanılamaz hâle geliyor.
 *
 * Liste bilerek kırpılıyor: eşleşen her satırı basmak, arama kutusuna her harf
 * yazıldığında yüzlerce satırı yeniden çizmek demek — kutu takılıyor. Aranan ürün zaten
 * ilk satırlarda çıkıyor, gerisi "daha fazla göster" ile geliyor.
 *
 * SIRALAMA SUNUCUDAN GELİYOR ve burada yeniden sıralanmıyor. Stoğu olanlar üstte, biteni
 * altta — bunu StockRepository.findByWarehouse yapıyor. Buradaki "Kalan" ise rafta kalanı
 * değil, sepete eklediklerinizi de düşülmüş hâlini gösteriyor; ona göre sıralamak, her
 * ekleyişte satırların yer değiştirmesi demek olurdu. Aynı ürüne ikinci kez tıklamak
 * isteyen kişi bir başkasına basardı. Sıra sabit kalmalı.
 */

const INITIAL_VISIBLE = 25;
const PAGE_STEP = 25;

/** Depoda kaydı olmayan ürünün satır numarası yoktur. */
const rowKey = (stock) => (stock.id == null ? `product-${stock.product.id}` : String(stock.id));

const lower = (value) => (value ? String(value).toLocaleLowerCase('tr-TR') : '');

export default function WarehouseStockPicker({
  stocks,
  loading = false,
  disabled = false,
  /** Bu satırdan kaç adet kaldığı — çağıran, sepete eklenenleri düşerek hesaplıyor. */
  availableFor,
  /** Kalanı olmayan satır da seçilebilsin mi; adet sınırı yine geçerlidir. */
  canSelect = (stock) => availableFor(stock) > 0,
  /** Biten ve eksideki satır da seçilir, kalan aşılabilir; eksiği çağıran sorar. */
  allowShortage = false,
  /** Verilirse depoda kaydı olmayan ürünler de aranır: `(metin) => Promise<{products, truncated}>`. */
  onSearchMissing,
  /** Kaydı olmayan ürünün hangi depo için seçildiği; depo değişince seçim düşer. */
  warehouseId,
  /** Kaydetme sürüyor; seçim değişmemeli. */
  locked = false,
  onSelect,
  onAdd,
  /** Verilirse yetersiz stok uyarısından rezerve dökümü açılır. */
  onShowReservations,
  emptyHint = 'Bu depoda stok bulunmuyor.',
}) {
  const [query, setQuery] = useState('');
  const [selectedKey, setSelectedKey] = useState('');
  const [missingPick, setMissingPick] = useState(null);
  const [quantity, setQuantity] = useState('');
  const [visible, setVisible] = useState(INITIAL_VISIBLE);
  const [error, setError] = useState('');
  const [triedToAdd, setTriedToAdd] = useState(false);

  const filtered = useMemo(() => {
    const q = query.trim();
    if (!q) return stocks;
    const needle = lower(q);
    return stocks.filter((s) => {
      const p = s.product || {};
      return (
        lower(p.name).includes(needle) || lower(p.sku).includes(needle) || lower(p.barcode).includes(needle)
      );
    });
  }, [stocks, query]);

  useEffect(() => {
    setVisible(INITIAL_VISIBLE);
  }, [query, stocks]);

  const shown = filtered.slice(0, visible);
  const missingRow =
    onSearchMissing && missingPick && String(missingPick.warehouse.id) === String(warehouseId)
      ? missingPick
      : null;
  const selected =
    stocks.find((s) => rowKey(s) === selectedKey) ||
    (missingRow && rowKey(missingRow) === selectedKey ? missingRow : null);
  const selectedRemaining = selected ? availableFor(selected) : 0;

  // Saklanmıyor, hesaplanıyor: sipariş bağlanınca kalan artar ve uyarı kendiliğinden kalkar.
  const exceeds =
    !allowShortage && triedToAdd && Boolean(selected) && parseInt(quantity, 10) > selectedRemaining;

  const select = (stock) => {
    setSelectedKey(stock ? rowKey(stock) : '');
    setMissingPick(stock && stock.id == null ? stock : null);
    setError('');
    setTriedToAdd(false);
    onSelect?.(stock);
  };

  const add = () => {
    if (!selected) {
      setError('Önce listeden bir ürün seçin.');
      return;
    }
    const parsed = parseInt(quantity, 10);
    if (!parsed || parsed < 1) {
      setError('Adet en az 1 olmalıdır.');
      return;
    }
    setError('');
    if (!allowShortage && parsed > selectedRemaining) {
      setTriedToAdd(true);
      return;
    }
    onAdd(selected, parsed);
    select(null);
    setQuantity('');
    setQuery('');
  };

  if (disabled) {
    return <div className="text-muted small">Önce çıkış deposunu seçin.</div>;
  }

  return (
    <div>
      <div className="input-group mb-2">
        <span className="input-group-text bg-light">
          <i className="fas fa-search text-muted"></i>
        </span>
        <input
          type="text"
          className="form-control"
          placeholder="Ürün adı, stok kodu veya barkod ile ara…"
          value={query}
          disabled={loading || (stocks.length === 0 && !onSearchMissing)}
          onChange={(e) => setQuery(e.target.value)}
        />
        {query && (
          <button type="button" className="btn btn-outline-secondary" onClick={() => setQuery('')}>
            Temizle
          </button>
        )}
      </div>

      <div className="d-flex justify-content-between small text-muted mb-2">
        <span>{stocks.length > 0 ? `${stocks.length} ürün` : 'Stok listesi hazır değil'}</span>
        {query && <span>{filtered.length} sonuç</span>}
      </div>

      {loading ? (
        <div className="d-flex align-items-center gap-2 py-3 text-muted">
          <span className="spinner-border spinner-border-sm text-primary"></span>
          Stoklar yükleniyor…
        </div>
      ) : filtered.length === 0 ? (
        <div className="alert alert-light border py-3 mb-0 small">
          <i className="fas fa-info-circle me-2 text-primary"></i>
          {query ? 'Arama kriterine uygun ürün bulunamadı.' : emptyHint}
        </div>
      ) : (
        <>
          <div
            className="table-responsive border rounded bg-white"
            style={{ maxHeight: 260, overflowY: 'auto' }}
          >
            <table className="table table-hover table-sm mb-0 align-middle">
              <thead className="table-light" style={{ position: 'sticky', top: 0, zIndex: 1 }}>
                <tr>
                  <th style={{ width: 38 }}></th>
                  <th className="small">Ürün</th>
                  <th className="small d-none d-sm-table-cell" style={{ width: 130 }}>
                    Stok Kodu
                  </th>
                  <th className="small text-center" style={{ width: 70 }}>
                    Kalan
                  </th>
                </tr>
              </thead>
              <tbody>
                {shown.map((s) => {
                  const remaining = availableFor(s);
                  const isSelected = selectedKey === rowKey(s);
                  const selectable = !locked && (allowShortage || canSelect(s));
                  return (
                    <tr
                      key={s.id}
                      className={isSelected ? 'table-primary' : undefined}
                      style={{ cursor: selectable ? 'pointer' : 'not-allowed' }}
                      onClick={() => {
                        if (selectable && !isSelected) select(s);
                      }}
                    >
                      <td className="text-center">
                        <input
                          type="radio"
                          className="form-check-input"
                          name="stockPick"
                          aria-label={s.product?.name || 'Ürün'}
                          checked={isSelected}
                          disabled={!selectable}
                          onChange={() => select(s)}
                        />
                      </td>
                      <td>
                        <div className="small fw-semibold">{s.product?.name || '-'}</div>
                        <small className="text-muted d-sm-none">{s.product?.sku}</small>
                      </td>
                      <td className="small d-none d-sm-table-cell text-muted">{s.product?.sku || '-'}</td>
                      <td className="text-center">
                        <span
                          className={`badge rounded-pill ${
                            remaining > 0
                              ? 'bg-success-subtle text-success-emphasis border border-success-subtle'
                              : remaining < 0
                                ? 'bg-danger-subtle text-danger-emphasis border border-danger-subtle'
                                : 'bg-secondary-subtle text-secondary-emphasis border border-secondary-subtle'
                          }`}
                        >
                          {remaining}
                        </span>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {filtered.length > visible && (
            <button
              type="button"
              className="btn btn-link btn-sm px-0 mt-1"
              onClick={() => setVisible((v) => v + PAGE_STEP)}
            >
              {filtered.length - visible} ürün daha göster
            </button>
          )}
        </>
      )}

      {onSearchMissing && !loading && (
        <MissingProductSearch
          key={`${warehouseId}-${query.trim()}`}
          query={query.trim()}
          onSearch={onSearchMissing}
          selectedProductId={selected && selected === missingRow ? missingRow.product.id : null}
          onSelect={(product) => select(unopenedRow(product, { id: warehouseId }))}
          disabled={locked}
        />
      )}

      {(error || exceeds) && (
        <div className="alert alert-warning py-2 px-3 small mt-2 mb-0" role="alert">
          <i className="fas fa-triangle-exclamation me-1"></i>
          {error || `Bu üründen çıkılabilecek en fazla adet: ${selectedRemaining}.`}
          {exceeds && onShowReservations && selected.reservedQuantity > 0 && (
            <>
              {' '}
              {selected.reservedQuantity} adet rezerve.{' '}
              <button
                type="button"
                className="btn btn-link btn-sm p-0 align-baseline"
                onClick={() => onShowReservations(selected)}
              >
                Rezerveyi kim tutuyor?
              </button>
            </>
          )}
        </div>
      )}

      <div className="row g-2 align-items-end mt-2">
        <div className="col-sm">
          <label className="form-label small mb-1">Seçilen ürün</label>
          <div className="form-control form-control-sm bg-light text-truncate">
            {selected ? (
              <>
                {selected.product?.name}
                <span className="text-muted"> · kalan {selectedRemaining}</span>
              </>
            ) : (
              <span className="text-muted">Listeden seçin</span>
            )}
          </div>
        </div>
        <div className="col-6 col-sm-3">
          <label className="form-label small mb-1" htmlFor="stock-pick-quantity">
            Adet
          </label>
          <input
            id="stock-pick-quantity"
            type="number"
            min="1"
            max={allowShortage ? undefined : selectedRemaining || undefined}
            className="form-control form-control-sm"
            value={quantity}
            disabled={!selected}
            onChange={(e) => setQuantity(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                // Formun kendi submit'ini tetiklemesin: burada Enter "kalemi ekle"
                // demek, "çıkışı kaydet" değil.
                e.preventDefault();
                add();
              }
            }}
          />
        </div>
        <div className="col-6 col-sm-auto d-grid">
          <label className="form-label small mb-1 d-none d-sm-block">&nbsp;</label>
          <button type="button" className="btn btn-sm btn-outline-primary" onClick={add}>
            <i className="fas fa-plus me-1"></i>
            Ekle
          </button>
        </div>
      </div>
    </div>
  );
}
