import React from 'react';
import { idText, idValue, useRegisterEntry } from '../../hooks/useRegisterEntry';
import { formatTRY } from '../../utils/money';
import { AmountField, BankField, DateField, DescriptionField, RegisterField } from './EntryFields';
import EntryWindow, { titleOf } from './EntryWindow';

const FROM = 'Hangi kasadan';
const TO = 'Hangi kasaya';
const KINDS = {
  BANK_DEPOSIT: {
    addTitle: 'Kasadan bankaya yatır',
    editTitle: 'Bankaya yatırmayı düzelt',
    lockedTitle: 'Bankaya yatırma kaydı',
    cancelTitle: 'Bankaya yatırmayı iptal et',
    registerLabel: FROM,
    note: 'Kasadan düşer, satış ya da gider sayılmaz.',
    cancelled: 'kasadaki nakde geri eklenir.',
    added: 'Bankaya yatırma kaydedildi.',
  },
  CASH_IN: {
    addTitle: 'Kasaya para koy',
    editTitle: 'Para koymayı düzelt',
    lockedTitle: 'Para koyma kaydı',
    cancelTitle: 'Para koymayı iptal et',
    registerLabel: TO,
    note: 'Kasadaki nakde eklenir, satış sayılmaz.',
    reasonProblem: 'Paranın neden konduğunu yazın, örneğin para üstü için.',
    cancelled: 'kasadaki nakitten düşer.',
    added: 'Kasaya para koyma kaydedildi.',
  },
  CASH_OUT: {
    addTitle: 'Kasadan para al',
    editTitle: 'Para almayı düzelt',
    lockedTitle: 'Para alma kaydı',
    cancelTitle: 'Para almayı iptal et',
    registerLabel: FROM,
    note: 'Kasadaki nakitten düşer, gider sayılmaz.',
    reasonProblem: 'Paranın neden alındığını yazın, örneğin kimin aldığını.',
    cancelled: 'kasadaki nakde geri eklenir.',
    added: 'Kasadan para alma kaydedildi.',
  },
  REGISTER_TRANSFER: {
    addTitle: 'Kasalar arası aktar',
    editTitle: 'Aktarımı düzelt',
    lockedTitle: 'Aktarım kaydı',
    cancelTitle: 'Aktarımı iptal et',
    registerLabel: FROM,
    note: 'Bir kasadan düşer, diğerine eklenir. Satış ya da gider sayılmaz.',
    cancelled: 'ilk kasaya geri döner.',
    added: 'Aktarım kaydedildi.',
  },
};

const formOf = ({ bankId, counterRegisterId }) => ({
  bankId: idText(bankId),
  counterRegisterId: idText(counterRegisterId),
});

/** Türün kullanmadığı alan null gönderilir. */
const reader = (type) => (form) => {
  const toBank = type === 'BANK_DEPOSIT';
  const toRegister = type === 'REGISTER_TRANSFER';
  const { reasonProblem } = KINDS[type];
  return {
    body: {
      bankId: toBank ? idValue(form.bankId) : null,
      counterRegisterId: toRegister ? idValue(form.counterRegisterId) : null,
    },
    problems: {
      bankId: toBank && !form.bankId ? 'Bankayı seçin.' : '',
      counterRegisterId: toRegister && !form.counterRegisterId ? 'Paranın gideceği kasayı seçin.' : '',
      description: reasonProblem && !form.description.trim() ? reasonProblem : '',
    },
  };
};

/**
 * Satış ya da gider olmayan nakit hareketi: BANK_DEPOSIT, CASH_IN, CASH_OUT, REGISTER_TRANSFER.
 * Özellikleri EntryModal ile aynıdır; registerId, düğmesine basılan kasadır.
 */
export default function CashMoveModal({
  type: newType,
  entry,
  date,
  branchId,
  registerId,
  closedDay,
  shownDate,
  onSaved,
  onClose,
  onReload,
}) {
  const type = entry?.type ?? newType;
  const kind = KINDS[type];
  const entryWindow = useRegisterEntry({
    type,
    entry,
    date,
    branchId,
    registerId,
    closedDay,
    shownDate,
    extraForm: { bankId: '', counterRegisterId: '' },
    formOf,
    read: reader(type),
    addedMessage: kind.added,
    mayBeSavedWarning: 'Kayıt yapılmış olabilir. Yeniden girmeden önce günün listesine bakın.',
    onSaved,
    onClose,
    onReload,
  });
  const { current, form, change, locked } = entryWindow;

  // Kaynak, seçili hedefle aynı yapılırsa hedef boşalır: iki kasa aynı olamaz.
  const changeSource = (field) => (value) => {
    change(field)(value);
    if (value === form.counterRegisterId) change('counterRegisterId')('');
  };

  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(kind, entryWindow)}
      cancelTitle={kind.cancelTitle}
      cancelNote={current && `${formatTRY(current.amount)} ${kind.cancelled}`}
    >
      <AmountField entryWindow={entryWindow} />
      <RegisterField
        entryWindow={{ ...entryWindow, change: changeSource }}
        label={kind.registerLabel}
        branchId={branchId}
      />
      {type === 'REGISTER_TRANSFER' && (
        <RegisterField
          entryWindow={entryWindow}
          field="counterRegisterId"
          label={TO}
          exclude={form.registerId}
        />
      )}
      {type === 'BANK_DEPOSIT' && <BankField entryWindow={entryWindow} label="Hangi bankaya" />}
      {!locked && <p className="gunluk-note">{kind.note}</p>}
      <DescriptionField entryWindow={entryWindow} label={kind.reasonProblem && 'Açıklama'} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}
