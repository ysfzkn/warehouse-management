import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { entryTexts, timeOf } from '../../utils/ledgerEntryTexts';
import { registerNames, storeToName } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import BankTag from './BankTag';

/** Defterin bir satırı, her tür için. onOpen(entry) kaydın penceresini açar; onOpen verilmeyen
 * satır tıklanmaz. disabled: başka pencere açılırken beklesin.
 * branchId: ekranda tek mağaza varsa o; yoksa kasalar mağazasıyla yazılır.
 * withDay: listede birden çok gün var; saat yerine gün yazar. */
export default function EntryRow({ entry, onOpen, disabled = false, branchId = null, withDay = false }) {
  const { me, setup } = useLedgerSetup();
  const [title, detail] = entryTexts(entry, {
    ...registerNames(entry, { setup, branchId }),
    store: storeToName({ setup, branchId, registerId: entry.registerId }),
  });
  const className = `gunluk-row${withDay ? ' gunluk-row-day' : ''}`;
  const content = (
    <>
      <span className="gunluk-muted gunluk-num">
        {withDay ? formatShortDayTr(entry.date, me.today) : timeOf(entry)}
      </span>{' '}
      <span>
        <b>{title}</b> <span className="gunluk-muted">{detail}</span> <BankTag entry={entry} />
      </span>{' '}
      <b className="gunluk-num">{formatTRY(entry.amount)}</b>
    </>
  );
  if (!onOpen) return <div className={className}>{content}</div>;
  return (
    <button type="button" className={className} disabled={disabled} onClick={() => onOpen(entry)}>
      {content}
    </button>
  );
}
