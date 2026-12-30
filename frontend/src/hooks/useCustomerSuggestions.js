import { useEffect, useState } from 'react';
import { ledgerApi } from '../utils/ledgerApi';

const WAIT_MS = 250;
const MIN_LETTERS = 2;
const NONE = [];

/**
 * Daha önce yazılmış ve (yöneticiye) sistemde kayıtlı müşteriler: [{ name, phone, registered }]. Yazmaya kısa ara verilince bir kez sorulur;
 * query null ise sorulmaz. Yalnızca o anki metnin önerileri döner. Öneri kolaylıktır: gelmezse
 * kişi adı kendisi yazar, hata gösterilmez.
 */
export function useCustomerSuggestions(query) {
  const wanted = query?.trim() ?? '';
  const [found, setFound] = useState({ query: '', people: NONE });
  useEffect(() => {
    if (wanted.length < MIN_LETTERS) return undefined;
    let current = true;
    const timer = setTimeout(async () => {
      try {
        const people = await ledgerApi.customers(wanted);
        if (current && Array.isArray(people)) setFound({ query: wanted, people });
      } catch {
        // Önerisiz devam edilir.
      }
    }, WAIT_MS);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [wanted]);
  return wanted.length >= MIN_LETTERS && found.query === wanted ? found.people : NONE;
}
