import { useAdminToast } from '../components/AdminToast';
import { windowFor } from '../components/gunluk/entryWindows';
import { writableRegisters, writableStores } from '../utils/ledgerRegisters';
import { useServerDay } from './useServerDay';

/** Hangi düğmenin beklediği: kasa satırlarında aynı işlem kasa başına bir kez bulunur. */
export const openingKey = (type, registerId) => (registerId ? `${type} ${registerId}` : type);

/**
 * Yeni kayıt penceresini açma. Önce sunucunun günü sorulur (useServerDay).
 *
 * - pickedDate: sayfada seçili geçmiş gün, bugün gösteriliyorsa null; branchId: seçili mağaza
 * - show, isOpen: sayfanın useLedgerWindow sonucundan
 * - openNew(type, registerId?): beklerken yeniden çağrılırsa bir şey yapmaz
 * - opening: beklenen düğmenin openingKey'i, yoksa null. Sayfa bu sırada pencere açan ya da gün ve
 *   mağaza değiştiren düğmelerini kapatır. Yine de değişirlerse gelen yanıt pencere açmaz.
 */
export function useNewEntryWindow({ pickedDate, branchId, show, isOpen }) {
  const toast = useAdminToast();
  const { opening, askDay } = useServerDay({ pageKey: `${pickedDate} ${branchId}`, isOpen });

  const openNew = (type, registerId) =>
    askDay(openingKey(type, registerId), (fresh) => {
      const date = pickedDate ?? fresh.me.today;
      // Satış, gider ve tahsilat kartla da girilebilir; öteki işlemler kasasız olmaz.
      const cashless = ['SALE', 'EXPENSE', 'INSTALMENT_COLLECTION'].includes(type);
      const places = cashless ? writableStores : writableRegisters;
      if (!places({ ...fresh, date, branchId }).length) {
        toast.warning('Bu güne kayıt ekleyebileceğiniz bir yer kalmadı.');
        return;
      }
      show(windowFor(type), { type, date, branchId, registerId });
    });

  return { opening, openNew };
}
