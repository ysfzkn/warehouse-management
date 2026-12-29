import React from 'react';
import { formatIsoDateTr } from '../../utils/date';
import { formatTRY } from '../../utils/money';
import { formatLedgerTime } from './EntryHistory';
import LedgerModal from './LedgerModal';

/** Gün kapanışının yazdığı kasa farkı. Elle değiştirilmez; ne yapılabileceğini lockReason söyler. */
export default function CountDetails({ entry, onClose }) {
  const { type, amount, date, branchName, registerName, createdBy, createdAt, lockReason } = entry;
  return (
    <LedgerModal title="Kasa farkı" onClose={onClose}>
      {lockReason && <p className="gunluk-note">{lockReason}</p>}
      <p>
        {branchName}, {registerName}: {formatIsoDateTr(date)} sayımında{' '}
        <b className="gunluk-num">{formatTRY(amount)}</b> {type === 'COUNT_SHORTAGE' ? 'eksik' : 'fazla'}{' '}
        çıktı.
      </p>
      <p className="gunluk-muted">Satışa ya da gidere eklenmez.</p>
      <p className="gunluk-muted">
        {createdBy} kapattı, {formatLedgerTime(createdAt)}
      </p>
    </LedgerModal>
  );
}
