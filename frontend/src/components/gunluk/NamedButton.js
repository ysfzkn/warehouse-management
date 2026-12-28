import React from 'react';

/** Satır düğmesi: ekranda yalnızca eylem yazar, ekran okuyucu neyin üzerinde olduğunu da okur.
 * quiet, bir satırda birden çok düğme varken ikincil olanlar içindir. */
export default function NamedButton({ action, name, onClick, quiet = false }) {
  return (
    <button
      type="button"
      className={`btn ${quiet ? 'btn-link' : 'btn-outline-secondary'} gunluk-row-btn`}
      aria-label={`${action}: ${name}`}
      onClick={onClick}
    >
      {action}
    </button>
  );
}
