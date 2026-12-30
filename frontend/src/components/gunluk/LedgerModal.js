import React, { useEffect, useId, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

const FIELDS = 'input, select, textarea';
const FOCUSABLE = `a[href], button, summary, ${FIELDS}`;

const enabled = (root, selector) =>
  [...root.querySelectorAll(selector)].filter((element) => !element.matches(':disabled'));

/** Açık listesi olan seçim kutusu. Listeyi sayfaya çizmeyen tarayıcı :open'ı tanımayabilir. */
const isListOpen = (element) => {
  try {
    return !!element?.closest?.('select')?.matches(':open');
  } catch {
    return false;
  }
};

const focusFirstField = (dialog) => (enabled(dialog, FIELDS)[0] ?? dialog).focus();

/** Açık pencereler, açılış sırasıyla; klavyeye yalnızca sonuncusu tepki verir. */
const openWindows = [];

/** Oturum uyarısı gibi başka bir pencere açıkken klavye ve odak onundur. */
const isBehindAnother = () =>
  [...document.querySelectorAll('[aria-modal="true"]')].some((other) => !openWindows.includes(other));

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
    const box = dialog.current;
    openWindows.push(box);
    focusFirstField(dialog.current);
    const warnBeforeLeaving = (event) => {
      if (!typed.current) return;
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', warnBeforeLeaving);
    return () => {
      window.removeEventListener('beforeunload', warnBeforeLeaving);
      openWindows.splice(openWindows.indexOf(box), 1);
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

  // Belgeden dinlenir: odak bir şekilde sayfaya düşse de Esc kapatır, Tab pencereye döndürür.
  useEffect(() => {
    const box = dialog.current;
    const reacts = () => openWindows[openWindows.length - 1] === box && !isBehindAnother();
    const onKeyDown = (event) => {
      if (!['Escape', 'Tab'].includes(event.key) || !reacts()) return;
      if (isListOpen(event.target)) return; // Tuş önce listeyi kapatır.
      if (event.key === 'Escape') {
        if (!busy) onClose();
        return;
      }
      const stops = enabled(box, FOCUSABLE);
      const [first, last] = [stops[0], stops[stops.length - 1]];
      const active = document.activeElement;
      const edges = event.shiftKey ? [first, box] : [last];
      if (stops.length && box.contains(active) && !edges.includes(active)) return;
      event.preventDefault();
      ((event.shiftKey ? last : first) ?? box).focus();
    };
    const onFocusIn = ({ target }) => {
      if (reacts() && !box.contains(target)) box.focus();
    };
    document.addEventListener('keydown', onKeyDown);
    document.addEventListener('focusin', onFocusIn);
    return () => {
      document.removeEventListener('keydown', onKeyDown);
      document.removeEventListener('focusin', onFocusIn);
    };
  }, [busy, onClose]);

  const submit = (event) => {
    event.preventDefault();
    if (busy || !onSubmit) return;
    setSubmits((count) => count + 1);
    onSubmit();
  };

  return createPortal(
    <div
      className="gunluk gunluk-overlay"
      role="presentation"
      onMouseDown={(event) => {
        // Arka plana basmak alandaki odağı ve imleci bozmasın.
        if (event.target === event.currentTarget) event.preventDefault();
      }}
    >
      <div
        ref={dialog}
        className="gunluk-window"
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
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
