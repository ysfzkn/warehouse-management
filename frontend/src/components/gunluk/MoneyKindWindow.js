import React, { useEffect, useRef, useState } from 'react';
import LedgerModal from './LedgerModal';
import '../../pages/gunluk/gunluk-banka.css';

/**
 * Bankadaki paranın ne için olduğunu sorar, sonra o kaydın kendi penceresini açar. Sayfanın gözünde
 * ikisi tek penceredir.
 *
 * - kinds: { type, name, detail, Modal }[]; props: seçilen pencereye olduğu gibi geçer
 */
export default function MoneyKindWindow({ title, question, kinds, props }) {
  const [picked, setPicked] = useState(null);
  // İkinci pencereyi açan düğme ilk pencereyle birlikte kalkar; odağı sayfadaki düğmeye bu döndürür.
  const opener = useRef(document.activeElement);
  useEffect(() => {
    const openedBy = opener.current;
    return () => openedBy?.focus?.();
  }, []);

  if (picked) return <picked.Modal {...props} type={picked.type} />;
  return (
    <LedgerModal title={title} onClose={props.onClose}>
      <p>{question}</p>
      <ul className="gunluk-kinds">
        {kinds.map((kind) => (
          <li key={kind.type}>
            <button type="button" className="gunluk-kind" onClick={() => setPicked(kind)}>
              <b>{kind.name}</b> <span className="gunluk-muted">{kind.detail}</span>
            </button>
          </li>
        ))}
      </ul>
    </LedgerModal>
  );
}
