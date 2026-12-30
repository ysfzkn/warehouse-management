import { useEffect, useState } from 'react';
import { ledgerApi } from '../utils/ledgerApi';
import { useLedgerRead } from './useLedgerRead';

const askEntries = (query) => ledgerApi.entries(query);

/**
 * Süzülmüş hareketlerin sayfalı listesi (GET /entries). filter page dışındaki sorgudur; null ise
 * istenmez. Süzgeç değişince ilk sayfaya döner. data, sayfalı yanıtın tamamıdır; kalanı
 * useLedgerRead'dendir. paging: sayfa başka yerde (adres çubuğunda) duruyorsa { page, setPage };
 * o zaman süzgeç değişince sayfayı sıfırlamak çağıranın işidir. ask: başka bir sayfalı liste için,
 * bileşenin dışında tanımlı istek.
 */
export function useEntryList(filter, paging, ask = askEntries) {
  const key = JSON.stringify(filter);
  const [picked, setPicked] = useState({ key, page: 0 });
  // Süzgeçle aynı çizimde sıfırlanır; yoksa önce yeni süzgecin eski sayfası istenirdi.
  const own = {
    page: picked.key === key ? picked.page : 0,
    setPage: (target) => setPicked({ key, page: target }),
  };
  const { page, setPage } = paging ?? own;
  const list = useLedgerRead(ask, filter && { ...filter, page });

  // Son sayfanın tek kaydı kalkmış olabilir; boş sayfada kalınmasın.
  const { data, stale } = list;
  const lastPage = data && !stale ? Math.max(data.totalPages - 1, 0) : null;
  useEffect(() => {
    if (lastPage !== null && page > lastPage) setPage(lastPage, { replace: true });
  }, [lastPage, page, setPage]);

  return { ...list, page, setPage };
}
