import { useCallback, useRef, useState } from 'react';
import axios from 'axios';

const PAGE_SIZE = 50;
const EMPTY = { items: [], total: null, page: 0, totalPages: 0, loading: true, error: '' };

/** Bir eksik listesinin gösterilen sayfası. Yenilerken eski satırlar ekranda kalır. */
const useShortageList = (url) => {
  const [list, setList] = useState(EMPTY);
  const page = useRef(0);
  const latest = useRef(0);

  const load = useCallback(
    async (requested = page.current) => {
      const request = ++latest.current;
      setList((prev) => ({ ...prev, loading: true, error: '' }));
      try {
        const { data } = await axios.get(url, { params: { page: requested, size: PAGE_SIZE } });
        if (request !== latest.current) return;
        const total = data?.total ?? 0;
        const totalPages = Math.ceil(total / PAGE_SIZE);
        if (requested > 0 && requested >= totalPages) {
          // Sayfanın son satırı kapanmış; boş sayfada "kayıt yok" demek yanıltırdı.
          await load(Math.max(0, totalPages - 1));
          return;
        }
        page.current = requested;
        setList({ items: data?.items ?? [], total, page: requested, totalPages, loading: false, error: '' });
      } catch (e) {
        if (request !== latest.current) return;
        const error = e?.response?.data?.message || 'Sunucuya ulaşılamadı. Lütfen tekrar deneyin.';
        setList((prev) => ({ ...prev, total: null, loading: false, error }));
      }
    },
    [url]
  );

  return [list, load];
};

/**
 * Tedarik edilecek ve eksi stok listeleri. Sayfa bunları kendi yenilemesinden bağımsız, yerinde
 * tazeleyebilsin diye ayrı durur: genel yenileme açık pencereleri söküyor.
 */
export default function useStockShortages() {
  const [supply, loadSupply] = useShortageList('/api/stocks/supply-needs');
  const [negative, loadNegative] = useShortageList('/api/stocks/negative');

  const reload = useCallback(() => Promise.all([loadSupply(), loadNegative()]), [loadSupply, loadNegative]);

  return {
    supply: { ...supply, load: loadSupply },
    negative: { ...negative, load: loadNegative },
    reload,
  };
}
