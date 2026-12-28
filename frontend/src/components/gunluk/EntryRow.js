import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { METHODS } from '../../utils/ledgerMethods';
import { registerNames, storeToName } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import { windowFor } from './entryWindows';

const paidWith = ({ method, bankName }, { register, store }) =>
  method === 'CASH'
    ? `${METHODS.CASH}, ${register}`
    : [`${METHODS[method]}, ${bankName}`, store].filter(Boolean).join(' · ');

const deductions = ({ commission, refundDeducted }) =>
  [
    `Banka kesintisi ${formatTRY(commission)}`,
    refundDeducted > 0 && `düşülen iade ${formatTRY(refundDeducted)}`,
  ]
    .filter(Boolean)
    .join(', ');

/** Türün başlığı ve alt satırı. Açıklaması olan kayıtta başlık açıklamadır, tür alta iner.
 * names: kasaların, gerekiyorsa mağazasıyla yazılan adları; store: kaydın ayrıca yazılacak mağazası. */
const TEXTS = {
  SALE: (entry, names) => [entry.description || 'Satış', paidWith(entry, names)],
  EXPENSE: (entry, names) =>
    entry.description
      ? [entry.description, `${entry.categoryName} · ${paidWith(entry, names)}`]
      : [entry.categoryName, paidWith(entry, names)],
  BANK_DEPOSIT: (entry, { register }) => [
    `${register} → ${entry.bankName}`,
    [`Elden yatırılan nakit, ${entry.createdBy}`, entry.description].filter(Boolean).join(' · '),
  ],
  BANK_SETTLEMENT: (entry) => [`${entry.bankName} kart ödemesi`, deductions(entry)],
  CASH_IN: (entry, { register }) => [entry.description, `Kasaya para konuldu, ${register}`],
  CASH_OUT: (entry, { register }) => [entry.description, `Kasadan para alındı, ${register}`],
  REGISTER_TRANSFER: (entry, { register, counterRegister }) => [
    `${register} → ${counterRegister}`,
    ['Kasalar arası aktarım', entry.description].filter(Boolean).join(' · '),
  ],
  COUNT_SURPLUS: (_, { register }) => ['Kasa farkı', `Sayımda fazla çıktı, ${register}`],
  COUNT_SHORTAGE: (_, { register }) => ['Kasa farkı', `Sayımda eksik çıktı, ${register}`],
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
 * tür ya da onOpen verilmeyen satır tıklanmaz. disabled: başka pencere açılırken beklesin.
 * branchId: ekranda tek mağaza varsa o; yoksa kasalar mağazasıyla yazılır. */
export default function EntryRow({ entry, onOpen, disabled = false, branchId = null }) {
  const { setup } = useLedgerSetup();
  const [title, detail] = TEXTS[entry.type](entry, {
    ...registerNames(entry, { setup, branchId }),
    store: storeToName({ setup, branchId, registerId: entry.registerId }),
  });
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
