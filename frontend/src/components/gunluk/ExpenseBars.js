import React from 'react';
import { formatTRY } from '../../utils/money';

const shareText = (amount, total) => {
  const share = (amount / total) * 100;
  return share < 0.1 ? '%0,1’den az' : `%${share.toLocaleString('tr-TR', { maximumFractionDigits: 1 })}`;
};

/**
 * Giderlerin türlere dağılımı, sunucunun sırasıyla (büyükten küçüğe). Çubuk yalnızca görseldir;
 * tutar ve pay yanında yazar. categoryId'si olmayan satır banka kesintisidir, gider türü değildir.
 */
export default function ExpenseBars({ total, lines }) {
  const largest = Math.max(...lines.map(({ amount }) => amount));
  return (
    <ul className="gunluk-spent">
      {lines.map(({ categoryId, name, amount }) => (
        <li key={categoryId ?? 'commission'}>
          <span className="gunluk-name">{name}</span>
          <div aria-hidden="true">
            <div
              data-testid="spent-bar"
              className={categoryId ? undefined : 'gunluk-spent-commission'}
              style={{ width: `${Math.max(1, (amount / largest) * 100)}%` }}
            />
          </div>
          <span className="gunluk-num">
            <b>{formatTRY(amount)}</b> <span className="gunluk-muted">{shareText(amount, total)}</span>
          </span>
        </li>
      ))}
    </ul>
  );
}
