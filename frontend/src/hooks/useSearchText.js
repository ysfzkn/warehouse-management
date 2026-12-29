import { useEffect, useRef, useState } from 'react';

const WAIT_MS = 300;

/**
 * Arama kutusunun metni: yazmaya 300 ms ara verilince onSearch(metin) bir kez çağrılır. applied,
 * geçerli olan aramadır; dışarıdan değişirse (geri tuşu, temizleme) kutu ona uyar.
 */
export function useSearchText(applied, onSearch) {
  const [text, setText] = useState(applied);
  const known = useRef(applied);
  const latest = useRef(onSearch);
  useEffect(() => {
    latest.current = onSearch;
  });
  useEffect(() => {
    if (known.current === applied) return;
    known.current = applied;
    setText(applied);
  }, [applied]);
  useEffect(() => {
    const wanted = text.trim();
    if (wanted === known.current) return undefined;
    const timer = setTimeout(() => {
      known.current = wanted;
      latest.current(wanted);
    }, WAIT_MS);
    return () => clearTimeout(timer);
  }, [text]);
  return [text, setText];
}
