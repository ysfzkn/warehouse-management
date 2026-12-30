import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { entryTexts, timeOf } from '../../utils/ledgerEntryTexts';
import { registerNames, storeToName } from '../../utils/ledgerRegisters';
import { signedTRY, toneOf } from '../../utils/ledgerTones';
import BankTag from './BankTag';
import CheckMark from './CheckMark';

/** Defterin bir satırı, her tür için. onOpen(entry) kaydın penceresini açar; onOpen verilmeyen
 * satır tıklanmaz. disabled: başka pencere açılırken beklesin.
 * branchId: ekranda tek mağaza varsa o; yoksa kasalar mağazasıyla yazılır.
 * withDay: listede birden çok gün var; saat yerine gün yazar.
 * onCheck(entry, checked): verilirse satırın başında "kontrol edildi" işareti durur. */
export default function EntryRow({
  entry,
  onOpen,
  onCheck,
  disabled = false,
  branchId = null,
  withDay = false,
}) {
  const { me, setup } = useLedgerSetup();
  const [title, detail] = entryTexts(entry, {
    ...registerNames(entry, { setup, branchId }),
    store: storeToName({ setup, branchId, registerId: entry.registerId, storeId: entry.branchId }),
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
      <b className={`gunluk-num ${toneOf(entry.type)}`.trim()}>{signedTRY(entry)}</b>
    </>
  );
  const row = onOpen ? (
    <button type="button" className={className} disabled={disabled} onClick={() => onOpen(entry)}>
      {content}
    </button>
  ) : (
    <div className={className}>{content}</div>
  );
  if (!onCheck) return row;
  return (
    <div className="gunluk-checked-row">
      <CheckMark entry={entry} name={`${title}, ${signedTRY(entry)}`} onCheck={onCheck} />
      {row}
    </div>
  );
}
