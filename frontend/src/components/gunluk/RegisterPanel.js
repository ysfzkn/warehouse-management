import React from 'react';
import { formatTRY } from '../../utils/money';
import { openingKey } from '../../hooks/useNewEntryWindow';
import NamedButton from './NamedButton';

const MOVES = [
  ['CASH_IN', 'Para koy'],
  ['CASH_OUT', 'Para al'],
  ['REGISTER_TRANSFER', 'Aktar'],
  ['BANK_DEPOSIT', 'Bankaya yatır'],
];

const closedText = (difference) => {
  if (difference === 0) return 'Kapandı, tam';
  return `Kapandı, ${formatTRY(Math.abs(difference))} ${difference < 0 ? 'eksik' : 'fazla'}`;
};

/** Kapanışın kendisi varsa bakiye gösterilmez: fark yazıldığı için sayılan tutara eşittir. */
function RegisterCash({ register: { balance, closing, locked } }) {
  if (!closing) {
    return (
      <>
        <b className="gunluk-num">{formatTRY(balance)}</b>
        {locked && <span className="gunluk-tag">Gün kapalı</span>}
      </>
    );
  }
  const { expected, counted, difference } = closing;
  return (
    <>
      <span className={`gunluk-tag gunluk-tag-${difference === 0 ? 'done' : 'wait'}`}>
        {closedText(difference)}
      </span>
      <span className="gunluk-keys gunluk-line-below">
        <span>
          Olması gereken <b className="gunluk-num">{formatTRY(expected)}</b>
        </span>
        <span>
          Sayılan <b className="gunluk-num">{formatTRY(counted)}</b>
        </span>
      </span>
    </>
  );
}

function CashMoves({ registerId, name, canTransfer, opening, onMove }) {
  return (
    <span className="gunluk-moves gunluk-line-below">
      {MOVES.filter(([type]) => type !== 'REGISTER_TRANSFER' || canTransfer).map(([type, action]) => {
        const busy = opening === openingKey(type, registerId);
        return (
          <NamedButton
            key={type}
            quiet
            action={action}
            name={name}
            busy={busy}
            disabled={!!opening && !busy}
            onClick={() => onMove(type, registerId)}
          />
        );
      })}
    </span>
  );
}

/**
 * Günün kasaları. registers: DayViewDto.registers.
 * - writableIds: kişinin o güne kayıt girebildiği kasalar; canTransfer: bunlardan başka kasa da var
 * - opening: açılması beklenen pencere (useNewEntryWindow); o sırada öteki düğmeler kapalıdır
 * - onMove(type, registerId), onClose(register), onReopen(register)
 */
export default function RegisterPanel({
  registers,
  writableIds,
  canTransfer,
  opening,
  onMove,
  onClose,
  onReopen,
}) {
  if (!registers.length) return <p className="gunluk-empty">Bu gün için açılmış kasa yok.</p>;
  return (
    <ul className="gunluk-lines">
      {registers.map((register) => {
        const { registerId, registerName, branchName, closing, closable, locked } = register;
        const name = `${branchName}, ${registerName}`;
        return (
          <li key={registerId}>
            <span>
              <b>{registerName}</b> <span className="gunluk-muted gunluk-under">{branchName}</span>
            </span>
            <RegisterCash register={register} />
            {closable && (
              <NamedButton
                disabled={!!opening}
                action="Say ve kapat"
                name={name}
                onClick={() => onClose(register)}
              />
            )}
            {closing?.reopenable && (
              <NamedButton
                disabled={!!opening}
                action="Günü aç"
                name={name}
                onClick={() => onReopen(register)}
              />
            )}
            {!locked && writableIds.includes(registerId) && (
              <CashMoves
                registerId={registerId}
                name={name}
                canTransfer={canTransfer}
                opening={opening}
                onMove={onMove}
              />
            )}
          </li>
        );
      })}
    </ul>
  );
}
