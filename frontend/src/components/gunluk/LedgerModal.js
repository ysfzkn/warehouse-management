import React, { useEffect, useId, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

const FIELDS = 'input, select, textarea';
const FOCUSABLE = `a[href], button, summary, ${FIELDS}`;

const enabled = (root, selector) =>
  [...root.querySelectorAll(selector)].filter((element) => !element.matches(':disabled'));

const focusFirstField = (dialog) => (enabled(dialog, FIELDS)[0] ?? dialog).focus();

/**
 * Günlük'ün bütün pencereleri. Açılınca ilk alana odaklanır, odağı içeride tutar, kapanınca açan
 * düğmeye döndürür. busy iken her şey kilitlidir ve pencere kapanmaz. onSubmit verilmezse yalnızca
 * "Kapat" düğmesi olur. Arka plana tıklamak yazılanları kaybettirmesin diye kapatmaz.
 */
export default function LedgerModal({
  title,
  onClose,
  onSubmit,
  submitLabel = 'Kaydet',
  busy = false,
  error,
  children,
}) {
  const titleId = useId();
  const dialog = useRef(null);
  // Çizim sırasında okunur; etkiler çalıştığında autoFocus'lu bir alan odağı almış olabilir.
  const opener = useRef(document.activeElement);
  const typed = useRef(false);
  const [submits, setSubmits] = useState(0);

  useEffect(() => {
    const openedBy = opener.current;
    focusFirstField(dialog.current);
    const warnBeforeLeaving = (event) => {
      if (!typed.current) return;
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', warnBeforeLeaving);
    return () => {
      window.removeEventListener('beforeunload', warnBeforeLeaving);
      openedBy?.focus?.();
    };
  }, []);

  // Pencerenin içeriği değişince (örneğin onay adımı) odaktaki düğme kalkmış olabilir.
  useEffect(() => {
    if (!dialog.current.contains(document.activeElement)) focusFirstField(dialog.current);
  }, [title]);

  // Kilitlenen düğme odağı sayfaya düşürür; Esc ve Tab çalışsın diye odak pencerede bekler.
  useEffect(() => {
    if (!busy) return undefined;
    const box = dialog.current;
    const before = document.activeElement;
    box.focus();
    return () => {
      if (box.contains(document.activeElement) || document.activeElement === document.body) before?.focus?.();
    };
  }, [busy]);

  useEffect(() => {
    if (submits) dialog.current.querySelector('[aria-invalid="true"]')?.focus();
  }, [submits]);

  const onKeyDown = (event) => {
    if (event.key === 'Escape') {
      event.stopPropagation();
      if (!busy) onClose();
    }
    if (event.key !== 'Tab') return;
    const stops = enabled(dialog.current, FOCUSABLE);
    const [first, last] = [stops[0], stops[stops.length - 1]];
    const active = document.activeElement;
    const atEdge = event.shiftKey ? active === first || active === dialog.current : active === last;
    if (!stops.length || atEdge) {
      event.preventDefault();
      (event.shiftKey ? last : first)?.focus();
    }
  };

  const submit = (event) => {
    event.preventDefault();
    if (busy || !onSubmit) return;
    setSubmits((count) => count + 1);
    onSubmit();
  };

  return createPortal(
    <div className="gunluk gunluk-overlay" role="presentation">
      <div
        ref={dialog}
        className="gunluk-window"
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        onKeyDown={onKeyDown}
      >
        <form noValidate onSubmit={submit} onInput={() => (typed.current = true)}>
          <fieldset disabled={busy}>
            <h2 id={titleId}>{title}</h2>
            {children}
            {error && (
              <p className="gunluk-error" role="alert">
                {error}
              </p>
            )}
            <div className="gunluk-bar gunluk-actions">
              <button type="button" className="btn btn-outline-secondary" onClick={onClose}>
                {onSubmit ? 'Vazgeç' : 'Kapat'}
              </button>
              {onSubmit && (
                <button type="submit" className="btn btn-primary">
                  {busy ? 'Kaydediliyor…' : submitLabel}
                </button>
              )}
            </div>
          </fieldset>
        </form>
      </div>
    </div>,
    document.body
  );
}
