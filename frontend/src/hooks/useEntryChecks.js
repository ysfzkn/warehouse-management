import { useLayoutEffect, useRef, useState } from 'react';
import { useAdminToast } from '../components/AdminToast';
import { errorMessage, ledgerApi } from '../utils/ledgerApi';

/** Sunucunun tek istekte kabul ettiği en çok satır. */
const MOST = 500;

const partsOf = (entries) =>
  Array.from({ length: Math.ceil(entries.length / MOST) }, (_, index) =>
    entries.slice(index * MOST, (index + 1) * MOST)
  );

const skippedText = (count) =>
  `${count} kayıt siz bakarken değiştiği için işaretlenmedi. Güncel hâline bakıp yeniden işaretleyin.`;

/**
 * Satırların "kontrol edildi" işareti. İşaret hemen görünür, sunucu kabul etmezse geri döner.
 *
 * - source: listenin sunucudan gelen verisi; yenisi gelince buradaki işaretlerin yerine o geçer
 * - refreshing: süren bir yenileme var. İşaretten önceki hâli getirebileceği için bir kez daha okunur
 * - apply(entry): kaydın işaretiyle görünen hâli
 * - check(entries, checked): işaretler ya da kaldırır; yanıtı beklenen satır atlanır
 */
export function useEntryChecks({ source, refreshing, reload }) {
  const toast = useAdminToast();
  const [marks, setMarks] = useState({});
  const waiting = useRef(new Set());
  const latest = useRef({});
  useLayoutEffect(() => {
    latest.current = { source, refreshing, reload };
  });

  const put = (entries, markOf) =>
    setMarks((old) => ({ ...old, ...Object.fromEntries(entries.map((entry) => [entry.id, markOf(entry)])) }));

  const send = async (entries, checked) => {
    entries.forEach(({ id }) => waiting.current.add(id));
    put(entries, () => ({ waiting: true, checkedAt: checked, checkedBy: null }));
    try {
      const { updated, skipped } = await ledgerApi.checkEntries({
        checked,
        entries: entries.map(({ id, version }) => ({ id, version })),
      });
      // Atlanan satırın işareti yazılmaz, sunucudaki hâli görünür.
      put(entries, () => null);
      put(updated, ({ checkedAt, checkedBy }) => ({ of: latest.current.source, checkedAt, checkedBy }));
      if (skipped.length) toast.warning(skippedText(skipped.length));
      if (skipped.length || latest.current.refreshing) latest.current.reload();
      return true;
    } catch (err) {
      put(entries, () => null);
      toast.error(`İşaret kaydedilemedi. ${errorMessage(err)}`);
      latest.current.reload();
      return false;
    } finally {
      entries.forEach(({ id }) => waiting.current.delete(id));
    }
  };

  const check = async (entries, checked) => {
    const free = entries.filter(({ id }) => !waiting.current.has(id));
    for (const part of partsOf(free)) {
      if (!(await send(part, checked))) return;
    }
  };

  const apply = (entry) => {
    const mark = marks[entry.id];
    if (!mark || !(mark.waiting || mark.of === source)) return entry;
    return { ...entry, checkedAt: mark.checkedAt, checkedBy: mark.checkedBy };
  };

  return { apply, check };
}
