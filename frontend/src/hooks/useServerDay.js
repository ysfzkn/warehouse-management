import { useLayoutEffect, useRef, useState } from 'react';
import { useAdminToast } from '../components/AdminToast';
import { useLedgerSetup } from './useLedgerSetup';

/** Bu kadar beklemeden sonra kişi yeniden basabilsin; ölü bağlantıda tarayıcı dakikalarca bekler. */
const WAIT_LIMIT_MS = 8000;

const withinLimit = (request) => {
  let timer;
  const limit = new Promise((resolve) => {
    timer = setTimeout(() => resolve(null), WAIT_LIMIT_MS);
  });
  return Promise.race([request, limit]).finally(() => clearTimeout(timer));
};

/**
 * Tarih taşıyan yeni bir pencereden önce sunucunun gününü sorma. Gece yarısını geçmiş ekran dünün
 * tarihiyle pencere açmasın diye; gün öğrenilemezse sebebi söylenir ve pencere açılmaz.
 *
 * - pageKey: sayfada seçili olanın (gün, mağaza, banka) metni; beklerken değişirse yanıt düşer
 * - isOpen: sayfanın useLedgerWindow sonucundan
 * - askDay(button, open): taze { me, setup } gelince open(fresh) çağrılır; beklerken yeniden
 *   çağrılırsa ya da açık pencere varsa bir şey yapmaz
 * - opening: beklenen düğmenin adı (button), yoksa null. Sayfa bu sırada pencere açan ya da
 *   seçimini değiştiren düğmelerini kapatır
 */
export function useServerDay({ pageKey, isOpen }) {
  const { reload } = useLedgerSetup();
  const toast = useAdminToast();
  const [opening, setOpening] = useState(null);
  const waiting = useRef(false);
  const page = useRef(null);

  // Düğme görünür görünmez basılabilir; boyamadan önce hazır olmalı.
  useLayoutEffect(() => {
    page.current = { pageKey };
    return () => {
      page.current = null;
    };
  }, [pageKey]);

  const askDay = async (button, open) => {
    if (waiting.current || isOpen()) return;
    waiting.current = true;
    setOpening(button);
    const askedOn = page.current;
    const fresh = await withinLimit(reload());
    waiting.current = false;
    setOpening(null);

    if (page.current !== askedOn || isOpen()) return;
    if (fresh) open(fresh);
    else toast.warning('Günün tarihi sunucudan alınamadı. Bağlantınızı kontrol edip yeniden basın.');
  };

  return { opening, askDay };
}
