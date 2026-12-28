import React from 'react';
import { METHODS } from '../../utils/ledgerMethods';
import { formatTRY } from '../../utils/money';
import { windowFor } from './entryWindows';

const paidWith = ({ method, bankName, registerName }) =>
  `${METHODS[method]}, ${method === 'CASH' ? registerName : bankName}`;

const deductions = ({ commission, refundDeducted }) =>
  [
    `Banka kesintisi ${formatTRY(commission)}`,
    refundDeducted > 0 && `düşülen iade ${formatTRY(refundDeducted)}`,
  ]
    .filter(Boolean)
    .join(', ');

/** Türün başlığı ve alt satırı. Açıklaması olan kayıtta başlık açıklamadır, tür alta iner. */
const TEXTS = {
  SALE: (entry) => [entry.description || 'Satış', paidWith(entry)],
  EXPENSE: (entry) =>
    entry.description
      ? [entry.description, `${entry.categoryName} · ${paidWith(entry)}`]
      : [entry.categoryName, paidWith(entry)],
  BANK_DEPOSIT: (entry) => [
    `${entry.registerName} → ${entry.bankName}`,
    ['Elden yatırılan nakit', entry.description].filter(Boolean).join(' · '),
  ],
  BANK_SETTLEMENT: (entry) => [`${entry.bankName} kart ödemesi`, deductions(entry)],
  CASH_IN: (entry) => [entry.description, `Kasaya para konuldu, ${entry.registerName}`],
  CASH_OUT: (entry) => [entry.description, `Kasadan para alındı, ${entry.registerName}`],
  REGISTER_TRANSFER: (entry) => [
    `${entry.registerName} → ${entry.counterRegisterName}`,
    ['Kasalar arası aktarım', entry.description].filter(Boolean).join(' · '),
  ],
  COUNT_SURPLUS: (entry) => ['Kasa farkı', `Sayımda fazla çıktı, ${entry.registerName}`],
  COUNT_SHORTAGE: (entry) => ['Kasa farkı', `Sayımda eksik çıktı, ${entry.registerName}`],
  OPENING_RECEIVABLE: (entry) => [
    entry.description || 'Devreden banka alacağı',
    `Devreden alacak, ${entry.bankName}`,
  ],
};

/** Giriş saati; kayıt sonradan başka bir güne girildiyse o günün saati değildir, gösterilmez. */
const timeOf = ({ createdAt, date }) => (createdAt.startsWith(date) ? createdAt.slice(11, 16) : '');

const waitsForBank = ({ type, method }) =>
  type === 'OPENING_RECEIVABLE' || (type === 'SALE' && method === 'CARD');

function BankTag({ settled }) {
  return settled ? (
    <span className="gunluk-tag gunluk-tag-done">Yattı</span>
  ) : (
    <span className="gunluk-tag gunluk-tag-wait">Bankada bekliyor</span>
  );
}

/** Defterin bir satırı, her tür için. onOpen(entry) kaydın penceresini açar; penceresi olmayan
 * tür ya da onOpen verilmeyen satır tıklanmaz. disabled: başka pencere açılırken beklesin. */
export default function EntryRow({ entry, onOpen, disabled = false }) {
  const [title, detail] = TEXTS[entry.type](entry);
  const content = (
    <>
      <span className="gunluk-muted gunluk-num">{timeOf(entry)}</span>{' '}
      <span>
        <b>{title}</b> <span className="gunluk-muted">{detail}</span>{' '}
        {waitsForBank(entry) && <BankTag settled={entry.settled} />}
      </span>{' '}
      <b className="gunluk-num">{formatTRY(entry.amount)}</b>
    </>
  );
  if (!onOpen || !windowFor(entry.type)) return <div className="gunluk-row">{content}</div>;
  return (
    <button type="button" className="gunluk-row" disabled={disabled} onClick={() => onOpen(entry)}>
      {content}
    </button>
  );
}
