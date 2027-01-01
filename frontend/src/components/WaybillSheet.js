import React, { useEffect, useId, useRef, useState } from 'react';
import { formatIsoDateTr } from '../utils/date';
import { formatCount, isWaiting, waybillTotals } from '../utils/waybill';
import './WaybillSheet.css';

const SEARCH_FROM = 8;
const EXTRAS = [
  { field: 'minStockLevel', label: 'Min. stok', placeholder: 'Yok' },
  { field: 'reservedQuantity', label: 'İleri teslim satış', placeholder: '0' },
  { field: 'consignedQuantity', label: 'Emanet', placeholder: '0' },
];

const matches = (item, query) =>
  [item.name, item.sku, item.brand]
    .filter(Boolean)
    .some((text) => text.toLocaleLowerCase('tr-TR').includes(query));

function SheetRow({ item, no, errors = {}, onChange, onRemove, onNext }) {
  const id = useId();
  const [open, setOpen] = useState(false);
  const written = EXTRAS.filter(({ field }) => Number(item[field]) > 0);
  const extrasProblem = EXTRAS.some(({ field }) => errors[field]);
  const [hadProblem, setHadProblem] = useState(false);
  // Hata gelince alanlar aynı çizimde açılır ki form imleci oraya koyabilsin; düzeltmeye başlanıp
  // hata silinince açık kalır.
  if (extrasProblem !== hadProblem) {
    setHadProblem(extrasProblem);
    if (extrasProblem) setOpen(true);
  }
  const quantityProblem = errors.quantity;
  return (
    <li className={isWaiting(item) ? 'waybill-waiting' : undefined}>
      <div className="waybill-row">
        <span className="waybill-no">{no}</span>
        <div className="waybill-name">
          <b>{item.name}</b>
          <small>{[item.sku, item.brand].filter(Boolean).join(' · ')}</small>{' '}
          <button type="button" className="waybill-more" aria-expanded={open} onClick={() => setOpen(!open)}>
            {written.length > 0
              ? written.map(({ field, label }) => `${label} ${item[field]}`).join(', ')
              : 'Min. stok, ileri teslim satış, emanet'}{' '}
            <i className={`fas fa-chevron-${open ? 'up' : 'down'}`} aria-hidden="true" />
          </button>
        </div>
        <input
          type="number"
          min="1"
          inputMode="numeric"
          className={`form-control ${quantityProblem ? 'is-invalid' : ''}`}
          aria-label={`${item.name} miktarı`}
          aria-invalid={quantityProblem ? true : undefined}
          aria-describedby={quantityProblem ? `${id}-problem` : undefined}
          placeholder="Adet"
          data-waybill-quantity=""
          value={item.quantity}
          onChange={(e) => onChange(item.productId, 'quantity', e.target.value)}
          onKeyDown={(e) => {
            if (e.key !== 'Enter') return;
            e.preventDefault(); // Enter yarım listeyi kaydetmesin, sıradaki satıra geçsin.
            onNext(e.currentTarget);
          }}
        />
        <button
          type="button"
          className="waybill-remove"
          aria-label={`${item.name} ürününü çıkar`}
          onClick={() => onRemove(item.productId)}
        >
          <i className="fas fa-times" aria-hidden="true" />
        </button>
      </div>
      {quantityProblem && (
        <p id={`${id}-problem`} className="waybill-problem">
          {quantityProblem}
        </p>
      )}
      {open && (
        <div className="waybill-extra">
          {EXTRAS.map(({ field, label, placeholder }) => (
            <div key={field}>
              <label htmlFor={`${id}-${field}`}>{label}</label>
              <input
                id={`${id}-${field}`}
                type="number"
                min="0"
                className={`form-control form-control-sm ${errors[field] ? 'is-invalid' : ''}`}
                placeholder={placeholder}
                value={item[field]}
                onChange={(e) => onChange(item.productId, field, e.target.value)}
              />
              {errors[field] && <div className="invalid-feedback">{errors[field]}</div>}
            </div>
          ))}
        </div>
      )}
    </li>
  );
}

/**
 * Stok girişinin irsaliye dökümü: eldeki kâğıtla satır satır karşılaştırılacak biçimde kaç kalem,
 * hangisinden kaç adet, toplam kaç adet. Ürün eklendikçe ve miktar yazıldıkça güncellenir.
 *
 * - items: eklenme sırasıyla, kâğıttaki sırayla aynı kalsın diye
 * - search: formda durur; kaydedilemeyince hatalı satır süzgecin arkasında kalmasın diye
 * - errors: { [productId]: { [alan]: sebep } }
 */
export default function WaybillSheet({
  items,
  irsaliyeNo,
  irsaliyeDate,
  warehouseName,
  errors,
  problem,
  search,
  onSearch,
  onChange,
  onRemove,
  onClear,
}) {
  const titleId = useId();
  const rows = useRef(null);
  const count = useRef(items.length);
  const { lines, units, missing } = waybillTotals(items);
  const searchable = lines >= SEARCH_FROM;
  const query = searchable ? search.trim().toLocaleLowerCase('tr-TR') : '';
  const shown = items
    .map((item, index) => ({ item, no: index + 1 }))
    .filter(({ item }) => !query || matches(item, query));

  // Arama kutusu kısa listede görünmez; eski arama sonraki irsaliyenin satırlarını gizlemesin.
  useEffect(() => {
    if (!searchable && search) onSearch('');
  }, [searchable, search, onSearch]);

  // Yeni ürün sona eklenir; uzun listede eklendiği görülsün.
  useEffect(() => {
    if (items.length > count.current && rows.current) rows.current.scrollTop = rows.current.scrollHeight;
    count.current = items.length;
  }, [items.length]);

  const goNext = (input) => {
    const inputs = [...rows.current.querySelectorAll('[data-waybill-quantity]')];
    const after = inputs.slice(inputs.indexOf(input) + 1);
    (after.find(({ value }) => !value) ?? after[0] ?? inputs.find(({ value }) => !value))?.focus();
  };

  return (
    <section className="waybill" aria-labelledby={titleId}>
      <div className="waybill-head">
        <div className="waybill-title">
          <h5 id={titleId}>İrsaliye dökümü</h5>
          {lines > 0 && (
            <button type="button" className="btn btn-outline-secondary btn-sm" onClick={onClear}>
              Listeyi boşalt
            </button>
          )}
        </div>
        <dl className="waybill-facts">
          <dt>İrsaliye no</dt>
          <dd>{irsaliyeNo || 'Yazılmadı'}</dd>
          <dt>Tarih</dt>
          <dd>{irsaliyeDate ? formatIsoDateTr(irsaliyeDate) : 'Yazılmadı'}</dd>
          <dt>Depo</dt>
          <dd>{warehouseName || 'Seçilmedi'}</dd>
        </dl>
        <div className="waybill-totals" role="status">
          <div>
            <strong>{formatCount(lines)}</strong> <span>kalem ürün</span>
          </div>
          <div>
            <strong>{formatCount(units)}</strong> <span>toplam adet</span>
          </div>
        </div>
        {missing > 0 && (
          <p className="waybill-missing">{formatCount(missing)} ürünün miktarı yazılmadı, toplama girmedi.</p>
        )}
      </div>
      {searchable && (
        <div className="waybill-search">
          <input
            type="search"
            className="form-control form-control-sm"
            aria-label="Dökümde ara"
            placeholder="Dökümde ara"
            value={search}
            onChange={(e) => onSearch(e.target.value)}
          />
        </div>
      )}
      {lines === 0 && (
        <p className="waybill-empty">
          Ürün listesinden bir ürüne basın, irsaliyedeki satırlar gibi burada sıralansın.
        </p>
      )}
      {lines > 0 && shown.length === 0 && <p className="waybill-empty">Dökümde böyle bir ürün yok.</p>}
      {shown.length > 0 && (
        <>
          <div className="waybill-columns" aria-hidden="true">
            <span>#</span>
            <span>Ürün</span>
            <span>Miktar</span>
            <span />
          </div>
          <ol className="waybill-rows" ref={rows}>
            {shown.map(({ item, no }) => (
              <SheetRow
                key={item.productId}
                item={item}
                no={no}
                errors={errors[item.productId]}
                onChange={onChange}
                onRemove={onRemove}
                onNext={goNext}
              />
            ))}
          </ol>
          <div className="waybill-foot">
            <span>Toplam, {formatCount(lines)} kalem</span>
            <span>{formatCount(units)} adet</span>
          </div>
        </>
      )}
      {problem && <p className="waybill-problem">{problem}</p>}
    </section>
  );
}
