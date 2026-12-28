import React from 'react';

/** Satır düğmesi: ekranda yalnızca eylem yazar, ekran okuyucu neyin üzerinde olduğunu da okur. */
export default function NamedButton({ action, name, onClick }) {
  return (
    <button
      type="button"
      className="btn btn-outline-secondary gunluk-row-btn"
      aria-label={`${action}: ${name}`}
      onClick={onClick}
    >
      {action}
    </button>
  );
}
