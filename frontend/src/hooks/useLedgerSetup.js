import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { useWorkspace } from '../components/WorkspaceContext';
import { onAuthChange } from '../utils/authEvents';
import { errorMessage, ledgerApi } from '../utils/ledgerApi';

const LedgerSetupContext = createContext(null);

const UNEXPECTED = 'Sunucudan beklenmeyen bir yanıt geldi. Biraz sonra yeniden deneyin.';

/** Aradaki bir vekil sunucu 200 koduyla HTML sayfası döndürebilir; o yanıt "yetki yok" demek değildir. */
const isExpected = (me, setup) =>
  typeof me?.today === 'string' &&
  [setup?.branches, setup?.banks, setup?.categories].every((items) => Array.isArray(items));

const signedInUser = () => localStorage.getItem('auth_user');

/**
 * Kişinin Günlük yetkileri, sunucunun bugünü (me.today) ve tanımlar (mağaza, kasa, banka, gider türü).
 * Gün tarayıcıdan okunmaz; sayfa yeniden öne gelince veri tazelenir ki gece yarısını geçen ekran
 * dünü bugün sanmasın. Oturumdaki kişi değişince öncekinin verisi beklemeden kalkar.
 */
export function LedgerSetupProvider({ children }) {
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const started = useRef(0);
  const applied = useRef(0);
  const pending = useRef(0);
  const user = useRef(signedInUser());
  const { reportLedgerAccess } = useWorkspace();

  /** Taze { me, setup } ile biter; başarısızsa null ile biter ve eldeki veri yerinde kalır. */
  const reload = useCallback(async () => {
    started.current += 1;
    const turn = started.current;
    const askedBy = user.current;
    pending.current += 1;
    setError(null);
    try {
      const [me, setup] = await Promise.all([ledgerApi.me(), ledgerApi.setup()]);
      if (askedBy !== user.current) return null;
      if (!isExpected(me, setup)) {
        if (turn === started.current) setError(UNEXPECTED);
        return null;
      }
      const fresh = { me, setup };
      if (turn > applied.current) {
        applied.current = turn;
        setData(fresh);
        reportLedgerAccess(me.hasAccess);
      }
      return fresh;
    } catch (err) {
      if (turn === started.current && askedBy === user.current) setError(errorMessage(err));
      return null;
    } finally {
      pending.current -= 1;
    }
  }, [reportLedgerAccess]);

  useEffect(
    () =>
      onAuthChange(() => {
        if (signedInUser() === user.current) return;
        user.current = signedInUser();
        setData(null);
        setError(null);
        if (user.current) reload();
      }),
    [reload]
  );

  useEffect(() => {
    reload();
    // Sekmeye dönüş çoğu tarayıcıda iki olayı birden atar; süren istek varken ikincisi atlanır.
    const refresh = () => {
      if (document.visibilityState === 'visible' && pending.current === 0) reload();
    };
    window.addEventListener('focus', refresh);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      window.removeEventListener('focus', refresh);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, [reload]);

  const value = useMemo(
    () => ({
      me: data?.me ?? null,
      setup: data?.setup ?? null,
      // Yalnızca gösterecek veri yokken: arka plandaki yenileme açık pencereleri sökmemeli.
      loading: !data && !error,
      error: data ? null : error,
      reload,
    }),
    [data, error, reload]
  );
  return <LedgerSetupContext.Provider value={value}>{children}</LedgerSetupContext.Provider>;
}

/** { me, setup, loading, error, reload }; yalnızca GunlukLayout içinde kullanılır. */
export const useLedgerSetup = () => useContext(LedgerSetupContext);
