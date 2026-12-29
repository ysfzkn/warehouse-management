import React from 'react';

/** Kart satışının ve devreden alacağın parası hesaba geçti mi; öteki kayıtlarda bir şey çizmez. */
export default function BankTag({ entry: { type, method, settled, cancelledAt } }) {
  const waitsForBank = type === 'OPENING_RECEIVABLE' || (type === 'SALE' && method === 'CARD');
  if (!waitsForBank || cancelledAt) return null;
  return settled ? (
    <span className="gunluk-state gunluk-state-done">Yattı</span>
  ) : (
    <span className="gunluk-state gunluk-state-wait">Bankada bekliyor</span>
  );
}
