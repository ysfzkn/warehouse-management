import React from 'react';

/**
 * Yeni kayıt penceresi açan düğme. opening, useNewEntryWindow'un beklediği düğmedir: basılan
 * "Açılıyor…" yazar ve odağı kaybetmesin diye kapatılmaz, ötekiler o sırada kapalıdır.
 */
export default function OpenButton({ type, opening, onOpen, className, disabled = false, children }) {
  const busy = opening === type;
  return (
    <button
      type="button"
      className={`btn ${className}`}
      aria-busy={busy || undefined}
      disabled={disabled || (!!opening && !busy)}
      onClick={() => onOpen(type)}
    >
      {busy ? 'Açılıyor…' : children}
    </button>
  );
}
