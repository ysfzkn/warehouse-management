import React from 'react';

/** Kartla alınan paranın (satış, taksit tahsilatı) ve devreden alacağın parası hesaba geçti mi; öteki kayıtlarda bir şey çizmez. */
export default function BankTag({ entry: { type, method, settled, cancelledAt } }) {
  const byCard = method === 'CARD' && ['SALE', 'INSTALMENT_COLLECTION'].includes(type);
  const waitsForBank = type === 'OPENING_RECEIVABLE' || byCard;
  if (!waitsForBank || cancelledAt) return null;
  return settled ? (
    <span className="gunluk-state gunluk-state-done">Yattı</span>
  ) : (
    <span className="gunluk-state gunluk-state-wait">Bankada bekliyor</span>
  );
}
