import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage, ledgerApi } from '../utils/ledgerApi';
import { useLedgerSetup } from './useLedgerSetup';

/**
 * Bir günün hareketleri, toplamları ve kasaları. Tanımlar her yenilendiğinde (sekmeye dönünce,
 * yeni kayıt penceresinden önce) yeniden istenir. Yalnızca son istenen günün yanıtı yazılır.
 *
 * - day: eldeki son yanıt; stale ise istenen günün ya da mağazanın değildir
 * - reload(): seçili günü yeniler, hata atmaz
 */
export function useDayView({ date, branchId }) {
  const { setup } = useLedgerSetup();
  const [shown, setShown] = useState(null);
  const [error, setError] = useState(null);
  const [loading, setLoading] = useState(true);
  const asked = useRef(null);
  const turn = useRef(0);

  const reload = useCallback(async () => {
    turn.current += 1;
    const mine = turn.current;
    const query = asked.current;
    const settle = (update) => {
      if (mine !== turn.current) return;
      update();
      setLoading(false);
    };
    setLoading(true);
    setError(null);
    try {
      const day = await ledgerApi.day(query.branchId ? query : { date: query.date });
      settle(() => setShown({ query, day }));
    } catch (err) {
      settle(() => setError(errorMessage(err)));
    }
  }, []);

  useEffect(() => {
    asked.current = { date, branchId };
    reload();
  }, [date, branchId, setup, reload]);

  const stale = !!shown && (shown.query.date !== date || shown.query.branchId !== branchId);
  return { day: shown?.day ?? null, stale, refreshing: loading || (stale && !error), error, reload };
}
