import React from 'react';
import LedgerModal from './LedgerModal';

/**
 * Silinemeyen, pasife alınan tanımın (mağaza, kasa, banka, gider türü) penceresi: alanlar, etkinlik
 * düğmesi ve pasife alma onayı. item yoksa yeni tanımdır. changed iken etkinlik değiştirilmez;
 * kayıtlı değerler gönderileceği için yazılanlar sessizce kaybolurdu.
 */
export default function DefinitionWindow({
  item,
  title,
  inactiveNote,
  changed,
  deactivating,
  onAskDeactivate,
  onSetActive,
  onClose,
  onSubmit,
  busy,
  error,
  children,
}) {
  const step = deactivating
    ? {
        title: `${item.name} pasife alınsın mı?`,
        onClose: () => onAskDeactivate(false),
        onSubmit: () => onSetActive(false),
        submitLabel: 'Pasife al',
      }
    : { title, onClose, onSubmit };
  return (
    <LedgerModal {...step} busy={busy} error={error}>
      {deactivating ? (
        <p>
          {inactiveNote} Eski kayıtlar görünmeye devam eder. İstediğinizde yeniden etkinleştirebilirsiniz.
        </p>
      ) : (
        <>
          {children}
          {item && (
            <div className="gunluk-bar">
              <button
                type="button"
                className="btn btn-outline-secondary"
                disabled={changed}
                onClick={() => (item.active ? onAskDeactivate(true) : onSetActive(true))}
              >
                {item.active ? 'Pasife al' : 'Yeniden etkinleştir'}
              </button>
              {changed && <span className="gunluk-muted">Önce yazdığınız değişikliği kaydedin.</span>}
            </div>
          )}
        </>
      )}
    </LedgerModal>
  );
}
