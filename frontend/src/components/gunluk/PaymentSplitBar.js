import React from 'react';
import { SALE_METHODS } from '../../utils/ledgerMethods';
import { shareText } from '../../utils/ledgerShare';
import { formatTRY } from '../../utils/money';

const PARTS = [
  ['CASH', 'cashSales'],
  ['CARD', 'cardSales'],
  ['TRANSFER', 'transferSales'],
  ['INSTALMENT', 'instalmentSales'],
];

/** Satışın ödeme şekline dağılımı. Çubuk yalnızca görseldir; tutarlar altında yazıyla durur. */
export default function PaymentSplitBar({ totals }) {
  // Taksitli satış yapmayan mağazada boş bir satır durmasın.
  const listed = PARTS.filter(([method, field]) => method !== 'INSTALMENT' || totals[field] > 0);
  return (
    <>
      {totals.sales > 0 && (
        <div className="gunluk-split" aria-hidden="true" data-testid="split-bar">
          {PARTS.filter(([, field]) => totals[field] > 0).map(([method, field]) => (
            <div
              key={method}
              className={`gunluk-method-${method}`}
              style={{ width: `${(totals[field] / totals.sales) * 100}%` }}
            />
          ))}
        </div>
      )}
      <ul className="gunluk-keys">
        {listed.map(([method, field]) => (
          <li key={method}>
            <i className={`gunluk-method-${method}`} aria-hidden="true" />
            {SALE_METHODS[method]} <b className="gunluk-num">{formatTRY(totals[field])}</b>
            {totals[field] > 0 && (
              <span className="gunluk-muted"> {shareText(totals[field], totals.sales)}</span>
            )}
          </li>
        ))}
      </ul>
    </>
  );
}
