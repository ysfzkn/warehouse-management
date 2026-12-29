import { useEffect, useState } from 'react';
import { ledgerApi } from '../utils/ledgerApi';
import { useLedgerRead } from './useLedgerRead';

const askEntries = (query) => ledgerApi.entries(query);

/**
 * Süzülmüş hareketlerin sayfalı listesi (GET /entries). filter page dışındaki sorgudur; null ise
 * istenmez. Süzgeç değişince ilk sayfaya döner. data, sayfalı yanıtın tamamıdır; kalanı
 * useLedgerRead'dendir.
 */
export function useEntryList(filter) {
  const key = JSON.stringify(filter);
  const [picked, setPicked] = useState({ key, page: 0 });
  // Süzgeçle aynı çizimde sıfırlanır; yoksa önce yeni süzgecin eski sayfası istenirdi.
  const page = picked.key === key ? picked.page : 0;
  const list = useLedgerRead(askEntries, filter && { ...filter, page });

  // Son sayfanın tek kaydı kalkmış olabilir; boş sayfada kalınmasın.
  const { data, stale } = list;
  const lastPage = data && !stale ? Math.max(data.totalPages - 1, 0) : null;
  useEffect(() => {
    if (lastPage !== null && page > lastPage) setPicked({ key, page: lastPage });
  }, [lastPage, page, key]);

  return { ...list, page, setPage: (target) => setPicked({ key, page: target }) };
}
