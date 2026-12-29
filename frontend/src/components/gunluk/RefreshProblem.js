import React from 'react';

/** Yenileme başarısız oldu ama eldeki rakamlar hâlâ ekranda. */
export default function RefreshProblem({ error, onRetry }) {
  return (
    <div className="gunluk-bar gunluk-muted" role="alert">
      Rakamlar yenilenemedi, güncel olmayabilir. {error}
      <button type="button" className="btn btn-outline-secondary" onClick={onRetry}>
        Yeniden dene
      </button>
    </div>
  );
}
