import { useCallback, useEffect, useRef, useState } from 'react';

const isLost = () => document.activeElement === document.body || document.activeElement.matches(':disabled');

/**
 * Yenilenen veri odaktaki düğmeyi kaldırdıysa ya da kapattıysa odağı target() öğesine taşır, yoksa
 * klavye kullanan kişi sayfanın başına düşerdi. Dönen işlev, yeni veri geldikten sonra çağrılır;
 * odak yerindeyse (örneğin açık bir pencerede) bir şey yapmaz.
 */
export function useRefocus(target) {
  const [asked, setAsked] = useState(0);
  const latest = useRef(target);
  useEffect(() => {
    latest.current = target;
  });
  // Çağrıldığı anda yeni veri henüz çizilmemiştir; bu etki o çizimden sonra çalışır.
  useEffect(() => {
    if (asked && isLost()) latest.current()?.focus({ preventScroll: true });
  }, [asked]);
  return useCallback(() => setAsked((count) => count + 1), []);
}
