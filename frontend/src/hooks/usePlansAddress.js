import { useSearchParams } from 'react-router-dom';
import { readPlanAddress, writePlanAddress } from '../utils/ledgerPlans';
import { useLedgerSetup } from './useLedgerSetup';

/**
 * Taksitler ekranının adres çubuğundaki hâli: süzgeçler, sayfa ve açık plan (?plan=<id>).
 *
 * - filters: { state, q, branchId }
 * - change(yenileri, { replace }): süzgeci değiştirir, ilk sayfaya döner. Geciken arama, bu arada
 *   açılan planı kapatmasın diye plan adreste kalır
 * - paging: usePlansList'in ikinci özelliği
 * - planId, openPlan(id), closePlan(): geçmişe adım eklemez
 */
export function usePlansAddress() {
  const { setup } = useLedgerSetup();
  const [params, setParams] = useSearchParams();
  const address = readPlanAddress(params, setup);
  const { page, planId, ...filters } = address;
  const showPlan = (id) => setParams(writePlanAddress({ ...address, planId: id }), { replace: true });

  return {
    filters,
    change: (next, options) => setParams(writePlanAddress({ ...filters, planId, ...next }), options),
    paging: {
      page,
      setPage: (target, options) => setParams(writePlanAddress({ ...address, page: target }), options),
    },
    planId,
    openPlan: showPlan,
    closePlan: () => showPlan(null),
  };
}
