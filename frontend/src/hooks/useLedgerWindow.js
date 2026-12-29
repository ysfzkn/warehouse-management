import React, { useCallback, useLayoutEffect, useRef, useState } from 'react';
import { windowFor } from '../components/gunluk/entryWindows';

/**
 * Sayfanın açık penceresi. element sayfada tek ve sabit bir yerde çizilir ki arkadaki veri
 * yenilenirken pencere sökülmesin. Pencere yalnızca kendini kapatır: geç gelen bir sonuç, yerine
 * açılmış başka pencereye dokunmaz.
 *
 * - show(Modal, props, afterSave): pencereyi açar; her açılış yeni pencere, yani yeni requestId'dir.
 *   afterSave verilmezse kayıttan sonra reload çağrılır; pencere açılırkenki değil, o andaki
 * - pageProps: açık pencereye sayfanın güncel hâliyle geçen özellikler, örneğin useRegisterEntry'nin
 *   shownDate ve closedDay'i
 * - openEntry(entry): kaydın türüne uyan pencereyi açar; EntryRow'a onOpen olarak verilir
 * - isOpen(): bekleyen bir işten sonra da güncel cevabı verir
 * - reload: sayfanın verisini yeniler; hata atmamalı
 */
export function useLedgerWindow(reload, pageProps) {
  const [open, setOpen] = useState(null);
  const opened = useRef(0);
  const openKey = useRef(null);
  const latestReload = useRef(reload);
  useLayoutEffect(() => {
    latestReload.current = reload;
  }, [reload]);
  const reloadNow = useCallback(() => latestReload.current(), []);

  const show = (Modal, props, afterSave = reloadNow) => {
    opened.current += 1;
    openKey.current = opened.current;
    setOpen({ Modal, props, afterSave, key: opened.current });
  };
  const close = (key) => {
    if (openKey.current !== key) return;
    openKey.current = null;
    setOpen(null);
  };

  return {
    show,
    openEntry: (entry) => show(windowFor(entry.type), { type: entry.type, entry }),
    isOpen: () => openKey.current !== null,
    element: open && (
      <open.Modal
        key={open.key}
        {...pageProps}
        {...open.props}
        onSaved={() => {
          close(open.key);
          open.afterSave();
        }}
        onClose={() => close(open.key)}
        onReload={reloadNow}
      />
    ),
  };
}
