import React from 'react';
import { METHODS } from '../../utils/ledgerMethods';
import { shareText } from '../../utils/ledgerShare';
import { formatTRY } from '../../utils/money';

const PARTS = [
  ['CASH', 'cashSales'],
  ['CARD', 'cardSales'],
  ['TRANSFER', 'transferSales'],
];

/** Satışın ödeme şekline dağılımı. Çubuk yalnızca görseldir; tutarlar altında yazıyla durur. */
export default function PaymentSplitBar({ totals }) {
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
        {PARTS.map(([method, field]) => (
          <li key={method}>
            <i className={`gunluk-method-${method}`} aria-hidden="true" />
            {METHODS[method]} <b className="gunluk-num">{formatTRY(totals[field])}</b>
            {totals[field] > 0 && (
              <span className="gunluk-muted"> {shareText(totals[field], totals.sales)}</span>
            )}
          </li>
        ))}
      </ul>
    </>
  );
}
