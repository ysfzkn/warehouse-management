import { useEffect } from 'react';
import { ledgerApi } from '../utils/ledgerApi';
import { useLedgerRead } from './useLedgerRead';

const askPlans = (query) => ledgerApi.plans(query);

/** Boş süzgeç gönderilmez. */
const queryOf = ({ state, q, branchId }) => ({ state, ...(q && { q }), ...(branchId && { branchId }) });

/** Süzülmüş planların sayfalı listesi; paging { page, setPage } adres çubuğundadır (usePlansAddress). */
export function usePlansList(filters, { page, setPage }) {
  const list = useLedgerRead(askPlans, { ...queryOf(filters), page });

  // Son sayfanın tek planı kapanmış olabilir; boş sayfada kalınmasın.
  const { data, stale } = list;
  const lastPage = data && !stale ? Math.max(data.totalPages - 1, 0) : null;
  useEffect(() => {
    if (lastPage !== null && page > lastPage) setPage(lastPage, { replace: true });
  }, [lastPage, page, setPage]);

  return { ...list, page, setPage };
}
