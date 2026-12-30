import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { netOf } from '../../utils/ledgerCommission';
import { saleTitle } from '../../utils/ledgerSettlements';
import { IN_TONE, OUT_TONE, toneOf } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';

const storeOf = ({ branchName }) => branchName ?? 'Devreden alacak';

/** Aynı adlı iki satış gününden ve mağazasından ayrılsın. */
const nameOf = (sale, today) =>
  [formatShortDayTr(sale.date, today), sale.branchName, saleTitle(sale), formatTRY(sale.amount)]
    .filter(Boolean)
    .join(', ');

function PickBox({ label, inputRef, ...input }) {
  return (
    <label className="gunluk-pick">
      <input {...input} ref={inputRef} type="checkbox" className="form-check-input" aria-label={label} />
    </label>
  );
}

/** Girilmeyen kesinti sıfır değildir; kaydın neti o zaman tutarın kendisi sayılır. */
const cutText = ({ expectedCommission }) => {
  if (expectedCommission === null || expectedCommission === undefined) return '—';
  return formatTRY(expectedCommission > 0 ? -expectedCommission : 0);
};

/**
 * Bankadan geçen kart satışları, kartla taksit tahsilatları ve devreden alacaklar: ödeme bekleyenler ya da bir ödemenin içindekiler.
 *
 * - onOpen(sale): satışın adına basınca; verilmezse ad düz yazıdır
 * - picking: seçim kutuları, { pickable, selected, onPick(ids), allRef }. pickable ve selected
 *   satış listesidir, onPick seçili kalacak id'leri alır. Seçilemeyen satırda kutu çıkmaz
 * - withNet: beklenen kesinti ve hesaba geçecek tutar da yazılır
 */
export default function SalesTable({ sales, onOpen, picking, withNet = false, disabled = false }) {
  const { me } = useLedgerSetup();
  const pickable = picking?.pickable.map(({ id }) => id) ?? [];
  const selected = picking?.selected.map(({ id }) => id) ?? [];
  const all = pickable.length > 0 && selected.length === pickable.length;
  const toggle = (id) =>
    picking.onPick(selected.includes(id) ? selected.filter((other) => other !== id) : [...selected, id]);

  return (
    <div className="gunluk-scroll">
      <table className="gunluk-table">
        <thead>
          <tr>
            {pickable.length > 0 && (
              <th>
                <PickBox
                  label="Hepsini seç"
                  inputRef={(box) => {
                    if (box) box.indeterminate = selected.length > 0 && !all;
                    picking.allRef.current = box;
                  }}
                  checked={all}
                  disabled={disabled}
                  onChange={() => picking.onPick(all ? [] : pickable)}
                />
              </th>
            )}
            <th>Gün</th>
            <th>Kayıt</th>
            <th className="gunluk-wide">Mağaza</th>
            <th className="gunluk-right">Tutar</th>
            {withNet && (
              <>
                <th className="gunluk-right gunluk-wide">Kesinti</th>
                <th className="gunluk-right gunluk-wide">Net</th>
              </>
            )}
          </tr>
        </thead>
        <tbody>
          {sales.map((sale) => (
            <tr key={sale.id}>
              {pickable.length > 0 && (
                <td>
                  {pickable.includes(sale.id) && (
                    <PickBox
                      label={`${nameOf(sale, me.today)} seç`}
                      checked={selected.includes(sale.id)}
                      disabled={disabled}
                      onChange={() => toggle(sale.id)}
                    />
                  )}
                </td>
              )}
              <td className="gunluk-num">{formatShortDayTr(sale.date, me.today)}</td>
              <td className="gunluk-name">
                {onOpen ? (
                  <button
                    type="button"
                    className="btn btn-link gunluk-cell-btn"
                    aria-label={`${nameOf(sale, me.today)} kaydını aç`}
                    disabled={disabled}
                    onClick={() => onOpen(sale)}
                  >
                    {saleTitle(sale)}
                  </button>
                ) : (
                  saleTitle(sale)
                )}
                {/* Telefonda mağaza sütunu yerine kaydın altında durur. */}
                <span className="gunluk-narrow gunluk-muted">{storeOf(sale)}</span>
              </td>
              <td className="gunluk-wide">{storeOf(sale)}</td>
              <td className="gunluk-num gunluk-right">
                <span className={toneOf(sale.type)}>{formatTRY(sale.amount)}</span>
                {/* Telefonda kesinti ve net sütunlarının yerine tutarın altında durur. */}
                {withNet && netOf(sale) < sale.amount && (
                  <span className="gunluk-narrow gunluk-muted">net {formatTRY(netOf(sale))}</span>
                )}
              </td>
              {withNet && (
                <>
                  <td className="gunluk-num gunluk-right gunluk-wide">
                    <span className={sale.expectedCommission > 0 ? OUT_TONE : undefined}>
                      {cutText(sale)}
                    </span>
                  </td>
                  <td className={`gunluk-num gunluk-right gunluk-wide ${IN_TONE}`}>
                    {formatTRY(netOf(sale))}
                  </td>
                </>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
