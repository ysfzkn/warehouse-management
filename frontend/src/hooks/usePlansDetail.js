import { isMissing, ledgerApi } from '../utils/ledgerApi';
import { useLedgerRead } from './useLedgerRead';

/** Plan iptal edilmiş ya da artık görülmüyorsa hata değil, null okunur. */
const askPlan = async ({ id }) => {
  try {
    return { plan: await ledgerApi.plan(id) };
  } catch (err) {
    if (isMissing(err)) return { plan: null };
    throw err;
  }
};

/**
 * Tek planın ayrıntısı: useLedgerRead sonucu, data { plan }. id yoksa istenmez. version değişince
 * yeniden okunur; o ana kadar eldeki stale sayılır.
 */
export const usePlansDetail = (id, version) => useLedgerRead(askPlan, id ? { id, version } : null);
