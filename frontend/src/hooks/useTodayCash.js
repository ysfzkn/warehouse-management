import { useEffect, useState } from 'react';
import { ledgerApi } from '../utils/ledgerApi';
import { useLedgerSetup } from './useLedgerSetup';

const WAITING = { balances: new Map(), askedWith: null, failed: false };

/**
 * Kasalardaki bugünkü nakit; hepsi için tek istek. Tanımlar her yenilendiğinde (kayıttan sonra,
 * sekmeye dönünce) ve gün değişince yeniden sorulur. Yenileme başarısızsa eski tutarlar da
 * bırakılır: değişmiş bir nakit doğruymuş gibi görünmesin.
 */
export function useTodayCash({ enabled }) {
  const { me, setup } = useLedgerSetup();
  const { today } = me;
  const [answer, setAnswer] = useState(WAITING);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!enabled) return undefined;
    let latest = true;
    const load = async () => {
      let next;
      try {
        const { registers } = await ledgerApi.day({ date: today });
        const balances = new Map(registers.map(({ registerId, balance }) => [registerId, balance]));
        next = { balances, askedWith: setup, failed: false };
      } catch {
        next = { ...WAITING, failed: true };
      }
      if (latest) setAnswer(next);
    };
    load();
    return () => {
      latest = false;
    };
  }, [enabled, today, setup, attempt]);

  return {
    failed: enabled && answer.failed,
    retry: () => {
      setAnswer(WAITING);
      setAttempt((count) => count + 1);
    },
    /** Tutar; kasa yanıtta yoksa null, henüz bilinmiyorsa undefined. */
    balanceOf: (registerId) =>
      answer.balances.get(registerId) ?? (answer.askedWith === setup ? null : undefined),
  };
}
