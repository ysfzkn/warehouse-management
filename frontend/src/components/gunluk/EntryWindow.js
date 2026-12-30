import React from 'react';
import EntryHistory, { formatLedgerTime } from './EntryHistory';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

function CancelFields({ entryWindow: { reason, setReason, tried }, note }) {
  return (
    <>
      <p>{note} Kimin, ne zaman, neden sildiği “İşlem kayıtları”nda durur.</p>
      <LedgerField
        label="Silme sebebi"
        value={reason}
        onChange={setReason}
        maxLength={300}
        autoComplete="off"
        problem={reason.trim() ? '' : 'Kaydı neden sildiğinizi yazın.'}
        showProblem={tried}
      />
    </>
  );
}

/** Kapalı günde nakit değişirse ne olacağı. */
function ClosedDayNote() {
  return (
    <p className="gunluk-note" role="status">
      Bu kasanın o günkü sayımı yapılmış. Sayılan nakit değişmez; olması gereken tutar ve gün sonu farkı
      yeniden hesaplanır.
    </p>
  );
}

/** Kaydı kim, ne zaman girdi; iptal düğmesi ve geçmişi. */
function EntryFooter({ entryWindow: { current, locked, askCancel } }) {
  return (
    <>
      <div className="gunluk-bar">
        <span className="gunluk-muted gunluk-grow">
          {current.createdBy} girdi, {formatLedgerTime(current.createdAt)}
        </span>
        {!locked && (
          <button type="button" className="btn btn-outline-secondary" onClick={() => askCancel(true)}>
            Kaydı sil
          </button>
        )}
      </div>
      <EntryHistory key={`${current.id} ${current.version}`} entryId={current.id} />
    </>
  );
}

/** Kaydın penceresinin başlığı: ekleme, düzeltme ya da yalnızca okunan kayıt. */
export const titleOf = ({ addTitle, editTitle, lockedTitle }, { current, locked }) => {
  if (!current) return addTitle;
  return locked ? lockedTitle : editTitle;
};

/**
 * useEntryWindow'un görünümü: alanlar (children), kilit sebebi, iptal adımı ve geçmiş.
 * cancelNote iptalin rakamlara etkisini söyler. Adımlar aynı LedgerModal'da kalır ki kapanınca
 * odak pencereyi açan düğmeye dönsün.
 */
export default function EntryWindow({ entryWindow, title, cancelTitle, cancelNote, children }) {
  const { current, locked, cancelling, busy, error } = entryWindow;
  const step = cancelling
    ? {
        title: cancelTitle,
        onClose: () => entryWindow.askCancel(false),
        onSubmit: entryWindow.cancelEntry,
        submitLabel: 'Sil',
      }
    : { title, onClose: entryWindow.close, onSubmit: locked ? undefined : entryWindow.submit };
  return (
    <LedgerModal {...step} busy={busy} error={error}>
      {entryWindow.changesClosedDay && <ClosedDayNote />}
      {cancelling ? (
        <CancelFields entryWindow={entryWindow} note={cancelNote} />
      ) : (
        <>
          {locked && <p className="gunluk-note">{current.lockReason}</p>}
          {children}
          {current && <EntryFooter entryWindow={entryWindow} />}
        </>
      )}
    </LedgerModal>
  );
}
