import { useSearchParams } from 'react-router-dom';
import { readFilters, writeFilters } from '../utils/ledgerFilters';
import { useLedgerSetup } from './useLedgerSetup';

const PAGE = 'page';

/**
 * Adres çubuğunda duran süzgeçler ve sayfa; yenilenince, paylaşılınca ve geri tuşunda korunur.
 *
 * - filters: yalnızca etkin ve geçerli süzgeçler (ledgerFilters)
 * - change(filters, { replace }): yeni süzgeçleri yazar, ilk sayfaya döner. replace geçmişe adım eklemez
 * - paging: useEntryList'in ikinci özelliği, { page, setPage(page, { replace }) }
 */
export function useLedgerAddress() {
  const data = useLedgerSetup();
  const [params, setParams] = useSearchParams();
  const filters = readFilters(params, data);
  const pageText = params.get(PAGE) ?? '';
  const page = /^\d{1,6}$/.test(pageText) ? Number(pageText) : 0;

  return {
    filters,
    // Birbirine uymayan seçimler (başka mağazanın kasası) adrese de yazılmaz.
    change: (next, options) => setParams(writeFilters(readFilters(writeFilters(next), data)), options),
    paging: {
      page,
      setPage: (target, options) => setParams(writeFilters({ ...filters, [PAGE]: target }), options),
    },
  };
}
