import { ledgerApi } from '../utils/ledgerApi';
import { useLedgerRead } from './useLedgerRead';
import { useLedgerSetup } from './useLedgerSetup';

const askDay = (query) => ledgerApi.day(query);

/** Bugünün kapanmış kasaları, pencerelerin closedDay'i; okunamazsa kapalı günü sunucu denetler. */
export function usePlansClosedDay() {
  const { today } = useLedgerSetup().me;
  const { data, stale, reload } = useLedgerRead(askDay, { date: today });
  const closed = ((!stale && data?.registers) || []).filter(({ locked }) => locked);
  return { closedDay: { date: today, registerIds: closed.map(({ registerId }) => registerId) }, reload };
}
