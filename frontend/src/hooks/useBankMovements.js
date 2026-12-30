import { useEffect, useState } from 'react';
import { ledgerApi } from '../utils/ledgerApi';
import { useLedgerRead } from './useLedgerRead';

const askMovements = ({ bankId, ...query }) => ledgerApi.bankMovements(bankId, query);

/**
 * Bir bankanın hesap hareketleri, sayfalı. filter: { bankId, from, to }; null ise istenmez. Sonucu
 * useEntryList'inki gibidir: banka ya da dönem değişince ilk sayfaya döner.
 */
export function useBankMovements(filter) {
  const key = JSON.stringify(filter);
  const [picked, setPicked] = useState({ key, page: 0 });
  const page = picked.key === key ? picked.page : 0;
  const setPage = (target) => setPicked({ key, page: target });
  const list = useLedgerRead(askMovements, filter && { ...filter, page });

  // Son sayfanın tek kaydı iptal edilmiş olabilir; boş sayfada kalınmasın.
  const { data, stale } = list;
  const lastPage = data && !stale ? Math.max(data.totalPages - 1, 0) : null;
  useEffect(() => {
    if (lastPage !== null && page > lastPage) setPicked({ key, page: lastPage });
  }, [lastPage, page, key]);

  return { ...list, page, setPage };
}
