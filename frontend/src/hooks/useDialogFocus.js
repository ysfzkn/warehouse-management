import { useEffect, useRef } from 'react';

const focusFirstAvailable = (ref, fallback) => (ref?.current || fallback)?.focus?.();

/** Basılan düğme kalkınca ya da kilitlenince tarayıcı odağı sayfaya bırakır. */
const hasLostFocus = () => {
  const active = document.activeElement;
  return !active || active === document.body || active.matches(':disabled');
};

/**
 * Başka bir formun üstünde açılan pencerenin klavye davranışı: odak içeride kalır, Esc kapatır,
 * kapanınca odak geri döner.
 *
 * @param locked işlem sürerken Esc kapatmaz
 * @param returnFocusRef kapanınca odaklanacak öğe; pencereyi açan düğme açılış anında kilitliyse
 *   verilmelidir, yoksa odak kaybolur
 */
export default function useDialogFocus({ onClose, locked = false, returnFocusRef = null }) {
  const dialogRef = useRef(null);

  useEffect(() => {
    const opener = document.activeElement;
    dialogRef.current?.focus();
    return () => focusFirstAvailable(returnFocusRef, opener);
  }, [returnFocusRef]);

  // Bağımlılık listesi bilerek yok: odak, içeriği değiştiren herhangi bir çizimde kaybolabilir.
  useEffect(() => {
    if (hasLostFocus()) dialogRef.current?.focus();
  });

  const onKeyDown = (event) => {
    if (event.key === 'Escape') {
      event.stopPropagation();
      if (!locked) onClose();
      return;
    }
    if (event.key !== 'Tab') return;
    const buttons = [...dialogRef.current.querySelectorAll('button:not(:disabled)')];
    if (buttons.length === 0) {
      event.preventDefault();
      return;
    }
    const first = buttons[0];
    const last = buttons[buttons.length - 1];
    const edge = event.shiftKey ? first : last;
    if (document.activeElement === edge || document.activeElement === dialogRef.current) {
      event.preventDefault();
      (event.shiftKey ? last : first).focus();
    }
  };

  return { dialogRef, onKeyDown };
}
