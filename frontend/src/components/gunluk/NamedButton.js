import React from 'react';

/** Satır düğmesi: ekranda yalnızca eylem yazar, ekran okuyucu neyin üzerinde olduğunu da okur.
 * quiet, bir satırda birden çok düğme varken ikincil olanlar içindir. busy, basılan düğmenin açacağı pencerenin beklendiğidir. */
export default function NamedButton({
  action,
  name,
  onClick,
  quiet = false,
  busy = false,
  disabled = false,
}) {
  const text = busy ? 'Açılıyor…' : action;
  return (
    <button
      type="button"
      className={`btn ${quiet ? 'btn-link' : 'btn-outline-secondary'} gunluk-row-btn`}
      aria-label={`${text}: ${name}`}
      aria-busy={busy || undefined}
      disabled={disabled}
      onClick={onClick}
    >
      {text}
    </button>
  );
}
