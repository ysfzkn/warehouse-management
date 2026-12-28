import React, { useRef, useState } from 'react';
import { windowFor } from '../components/gunluk/entryWindows';

/**
 * Sayfanın açık penceresi. element sayfada tek ve sabit bir yerde çizilir ki arkadaki veri
 * yenilenirken pencere sökülmesin.
 *
 * - show(Modal, props): pencereyi açar; her açılış yeni pencere, yani yeni requestId'dir
 * - openEntry(entry): kaydın türüne uyan pencereyi açar; EntryRow'a onOpen olarak verilir
 * - reload(): sayfanın verisini yeniler; hata atmamalı
 */
export function useLedgerWindow(reload) {
  const [open, setOpen] = useState(null);
  const opened = useRef(0);

  const show = (Modal, props) => {
    opened.current += 1;
    setOpen({ Modal, props, key: opened.current });
  };
  const close = () => setOpen(null);
  const saved = () => {
    close();
    reload();
  };

  return {
    show,
    openEntry: (entry) => show(windowFor(entry.type), { type: entry.type, entry }),
    element: open && (
      <open.Modal key={open.key} {...open.props} onSaved={saved} onClose={close} onReload={reload} />
    ),
  };
}
