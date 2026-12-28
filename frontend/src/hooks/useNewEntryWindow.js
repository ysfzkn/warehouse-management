import { useLayoutEffect, useRef, useState } from 'react';
import { useAdminToast } from '../components/AdminToast';
import { windowFor } from '../components/gunluk/entryWindows';
import { writableRegisters } from '../utils/ledgerRegisters';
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

/** Hangi düğmenin beklediği: kasa satırlarında aynı işlem kasa başına bir kez bulunur. */
export const openingKey = (type, registerId) => (registerId ? `${type} ${registerId}` : type);

/**
 * Yeni kayıt penceresini açma. Gece yarısını geçmiş ekran dünün tarihiyle pencere açmasın diye
 * önce sunucunun günü sorulur; öğrenilemezse pencere açılmaz.
 *
 * - pickedDate: sayfada seçili geçmiş gün, bugün gösteriliyorsa null; branchId: seçili mağaza
 * - show, isOpen: sayfanın useLedgerWindow sonucundan
 * - openNew(type, registerId?): beklerken yeniden çağrılırsa bir şey yapmaz
 * - opening: beklenen düğmenin openingKey'i, yoksa null. Sayfa bu sırada pencere açan ya da gün ve
 *   mağaza değiştiren düğmelerini kapatır. Yine de değişirlerse gelen yanıt pencere açmaz.
 */
export function useNewEntryWindow({ pickedDate, branchId, show, isOpen }) {
  const { reload } = useLedgerSetup();
  const toast = useAdminToast();
  const [opening, setOpening] = useState(null);
  const waiting = useRef(false);
  const page = useRef(null);

  // Düğme görünür görünmez basılabilir; boyamadan önce hazır olmalı.
  useLayoutEffect(() => {
    page.current = { pickedDate, branchId };
    return () => {
      page.current = null;
    };
  }, [pickedDate, branchId]);

  const openNew = async (type, registerId) => {
    if (waiting.current || isOpen()) return;
    waiting.current = true;
    setOpening(openingKey(type, registerId));
    const askedOn = page.current;
    const fresh = await withinLimit(reload());
    waiting.current = false;
    setOpening(null);

    if (page.current !== askedOn || isOpen()) return;
    if (!fresh) {
      toast.warning('Günün tarihi sunucudan alınamadı. Bağlantınızı kontrol edip yeniden basın.');
      return;
    }
    const date = pickedDate ?? fresh.me.today;
    if (!writableRegisters({ ...fresh, date, branchId }).length) {
      toast.warning('Bu güne kayıt ekleyebileceğiniz bir kasa kalmadı.');
      return;
    }
    show(windowFor(type), { type, date, branchId, registerId });
  };

  return { opening, openNew };
}
