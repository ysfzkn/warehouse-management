import React, { useRef } from 'react';
import { useRefocus } from '../../hooks/useRefocus';
import { checkedText } from '../../utils/ledgerEntryTexts';

/** Günün kaçta kaçının kontrol edildiği. left: kişinin işaretleyebileceği kalan kayıtlar.
 * canCheck: günde işaretleyebildiği kayıt var; yoksa kontrolü kimin yaptığı yazar. */
export default function CheckProgress({ total, checked, left, canCheck, onCheck }) {
  const box = useRef(null);
  // Kalan olmayınca düğme kalkar; odak sayfanın başına düşmesin.
  const refocus = useRefocus(() => box.current);
  if (!total) return null;
  return (
    <section
      className="gunluk-card gunluk-checks"
      aria-label="Günün kontrolü"
      ref={box}
      tabIndex={-1}
      data-done={checked >= total || undefined}
    >
      <p className="gunluk-grow" role="status">
        {checkedText(checked, total)}
      </p>
      {!canCheck && checked < total && <p className="gunluk-muted">Kontrolü mağazayı yöneten kişi yapar.</p>}
      {left.length > 0 && (
        <button
          type="button"
          className="btn btn-outline-secondary gunluk-row-btn"
          onClick={() => {
            onCheck(left, true);
            refocus();
          }}
        >
          <i className="fas fa-check-double me-2" aria-hidden="true" />
          Hepsini işaretle
        </button>
      )}
      <div className="gunluk-progress" aria-hidden="true">
        <div style={{ width: `${Math.min(100, (checked / total) * 100)}%` }} />
      </div>
    </section>
  );
}
