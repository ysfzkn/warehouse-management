import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage } from '../utils/ledgerApi';
import { useLedgerSetup } from './useLedgerSetup';

/**
 * Bir Günlük listesini okuma. params ya da tanımlar değişince (sekmeye dönünce, yeni pencereden
 * önce) yeniden istenir; yalnızca son isteğin yanıtı yazılır.
 *
 * - ask(params): bileşenin dışında tanımlı istek; params null ise istek yapılmaz
 * - data: eldeki son yanıt; stale ise şimdiki params'ın değildir
 * - reload(): şimdiki params ile yeniler, hata atmaz
 */
export function useLedgerRead(ask, params = {}) {
  const { setup } = useLedgerSetup();
  const query = JSON.stringify(params);
  const [shown, setShown] = useState(null);
  const [error, setError] = useState(null);
  const [loading, setLoading] = useState(true);
  const latest = useRef(query);
  const turn = useRef(0);

  const reload = useCallback(async () => {
    turn.current += 1;
    const mine = turn.current;
    const asked = latest.current;
    const wanted = JSON.parse(asked);
    setError(null);
    setLoading(!!wanted);
    if (!wanted) return;
    const finish = (update) => {
      if (mine !== turn.current) return;
      update();
      setLoading(false);
    };
    try {
      const data = await ask(wanted);
      finish(() => setShown({ query: asked, data }));
    } catch (err) {
      finish(() => setError(errorMessage(err)));
    }
  }, [ask]);

  useEffect(() => {
    latest.current = query;
    reload();
  }, [query, setup, reload]);

  const stale = !!shown && shown.query !== query;
  return { data: shown?.data ?? null, stale, refreshing: loading || (stale && !error), error, reload };
}
