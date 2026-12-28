import React from 'react';

/** Günlük ekranlarının ilk yükleme görünümü. */
export default function LedgerLoading() {
  return (
    <div role="status" className="gunluk-loading">
      <span className="visually-hidden">Yükleniyor…</span>
      <div className="skeleton" />
      <div className="skeleton" />
    </div>
  );
}
