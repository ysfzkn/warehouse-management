import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatDayTr, formatIsoDateTr } from '../../utils/date';
import { entryTexts, TYPE_NAMES } from '../../utils/ledgerEntryTexts';
import { registerNames } from '../../utils/ledgerRegisters';
import { signedTRY } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import ChangeLines from './ChangeLines';

const ENTRY_ACTIONS = {
  CREATE: ['ekledi', 'fa-plus', 'add'],
  UPDATE: ['düzeltti', 'fa-pen', 'edit'],
  CANCEL: ['sildi', 'fa-trash', 'remove'],
};
const CLOSING_ACTIONS = {
  CLOSE: ['günü kapattı', 'fa-lock', 'lock'],
  REOPEN: ['günü yeniden açtı', 'fa-lock-open', 'lock'],
  UPDATE: ['kapalı günün kaydını değiştirdi, gün sonu farkı yeniden hesaplandı', 'fa-calculator', 'edit'],
};

/** Kaydın o işlemdeki hâli. Taksit vadesi değişikliği kaydın alanlarını taşımaz, şimdikiler kalır. */
const entryThen = ({ entry, before, after }) => {
  const then = after?.date ? after : before;
  if (!then?.date) return entry;
  // Tahsilatın müşterisi planındadır, kendi eski hâlinde yazmaz.
  const customerName =
    then.customerName ?? (entry.type === 'INSTALMENT_COLLECTION' ? entry.customerName : null);
  return { ...entry, ...then, customerName, branchId: then.registerBranchId };
};

function EntrySubject({ row, onOpen }) {
  const { setup } = useLedgerSetup();
  const { entry, action, changedAt, before, after } = row;
  const then = entryThen(row);
  // Mağazası aşağıda ayrıca yazar.
  const [title, detail] = entryTexts(then, registerNames(then, { setup, branchId: then.branchId }));
  const type = TYPE_NAMES[then.type];
  const store = setup.branches.length > 1 && (then.branchName ?? entry.branchName);
  return (
    <>
      <div>
        <button
          type="button"
          className="btn btn-link gunluk-cell-btn"
          aria-label={`${type}, ${title}, ${signedTRY(then)} kaydını aç`}
          onClick={() => onOpen(entry)}
        >
          {title}
        </button>{' '}
        <b className="gunluk-num">{signedTRY(then)}</b>
      </div>
      <div className="gunluk-muted">
        {[
          title !== type && type,
          detail,
          store,
          then.date !== changedAt.slice(0, 10) && `${formatIsoDateTr(then.date)} gününün kaydı`,
        ]
          .filter(Boolean)
          .join(' · ')}
      </div>
      {action === 'UPDATE' && (
        <div className="gunluk-audit-changes">
          <ChangeLines before={before} after={after} />
        </div>
      )}
    </>
  );
}

function ClosingSubject({ row: { action, before, after } }) {
  const { setup } = useLedgerSetup();
  const { branchName, registerName, date, counted, expected } = after ?? before;
  const difference = Math.round((counted - expected) * 100) / 100;
  return (
    <>
      <div>
        <b>{[setup.branches.length > 1 && branchName, registerName].filter(Boolean).join(', ')}</b>{' '}
        {formatIsoDateTr(date)} günü
      </div>
      <div className="gunluk-muted">
        Sayılan {formatTRY(counted)} · Olması gereken {formatTRY(expected)} · Fark {formatTRY(difference)}
      </div>
      {action === 'UPDATE' && (
        <div className="gunluk-audit-changes">
          <ChangeLines before={before} after={after} />
        </div>
      )}
    </>
  );
}

function AuditRow({ row, onOpen }) {
  const { subjectType, action, changedBy, changedAt, reason } = row;
  const isEntry = subjectType === 'ENTRY';
  const [verb, icon, tone] = (isEntry ? ENTRY_ACTIONS : CLOSING_ACTIONS)[action];
  // Yeniden hesaplamanın sebebini sunucu yazar, başlık onu zaten söyler.
  const showsReason = reason && (isEntry || action !== 'UPDATE');
  return (
    <li className="gunluk-audit-row">
      <span className={`gunluk-audit-icon gunluk-audit-${tone}`} aria-hidden="true">
        <i className={`fas ${icon}`} />
      </span>
      <div className="gunluk-audit-body">
        <div className="gunluk-audit-who">
          <span>
            <b>{changedBy}</b> {verb}
          </span>
          <time className="gunluk-muted gunluk-num" dateTime={changedAt}>
            {changedAt.slice(11, 16)}
          </time>
        </div>
        {isEntry ? <EntrySubject row={row} onOpen={onOpen} /> : <ClosingSubject row={row} />}
        {showsReason && <div className="gunluk-audit-reason">Sebep: {reason}</div>}
      </div>
    </li>
  );
}

const byDay = (rows) => {
  const days = new Map();
  rows.forEach((row) => {
    const day = row.changedAt.slice(0, 10);
    days.set(day, [...(days.get(day) ?? []), row]);
  });
  return [...days];
};

/** İşlem kayıtları, yapıldıkları güne göre bölümlü. rows: sunucunun sırası, yeniden eskiye. */
export default function AuditList({ rows, onOpen }) {
  return byDay(rows).map(([day, dayRows]) => (
    <div key={day}>
      <h2 className="gunluk-audit-day">{formatDayTr(day)}</h2>
      <ul className="gunluk-audit">
        {dayRows.map((row) => (
          <AuditRow key={row.id} row={row} onOpen={onOpen} />
        ))}
      </ul>
    </div>
  ));
}
