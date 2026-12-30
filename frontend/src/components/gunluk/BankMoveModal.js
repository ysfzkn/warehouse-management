import React from 'react';
import { useEntryWindow } from '../../hooks/useEntryWindow';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { idText, idValue, useRegisterEntry } from '../../hooks/useRegisterEntry';
import { amountProblem, amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { itemName } from '../../utils/ledgerItems';
import { formatTRY } from '../../utils/money';
import { AmountField, BankField, DateField, DescriptionField, RegisterField } from './EntryFields';
import EntryWindow, { titleOf } from './EntryWindow';
import LedgerField from './LedgerField';
import '../../pages/gunluk/gunluk-banka.css';

const MAY_BE_SAVED = 'Kayıt yapılmış olabilir. Yeniden girmeden önce bankanın hesap hareketlerine bakın.';

const KINDS = {
  BANK_IN: {
    addTitle: 'Hesaba gelen para',
    editTitle: 'Hesaba gelen parayı düzelt',
    lockedTitle: 'Hesaba gelen para kaydı',
    cancelTitle: 'Hesaba gelen parayı iptal et',
    bankLabel: 'Hangi hesaba geldi',
    note: 'Hesaba eklenir, satış sayılmaz. Kasadaki nakit değişmez.',
    reasonProblem: 'Paranın neden geldiğini yazın, örneğin ortaktan gelen para.',
    cancelled: 'hesaptan düşer.',
    added: 'Hesaba gelen para kaydedildi.',
  },
  BANK_OUT: {
    addTitle: 'Hesaptan ödeme',
    editTitle: 'Hesaptan ödemeyi düzelt',
    lockedTitle: 'Hesaptan ödeme kaydı',
    cancelTitle: 'Hesaptan ödemeyi iptal et',
    bankLabel: 'Hangi hesaptan ödendi',
    note: 'Hesaptan düşer, gider sayılmaz. Kasadaki nakit değişmez.',
    reasonProblem: 'Ödemenin ne için olduğunu yazın, örneğin kredi kartı borcu.',
    cancelled: 'hesaba geri eklenir.',
    added: 'Hesaptan ödeme kaydedildi.',
  },
};

const readBankMove = (reasonProblem) => (form) => ({
  body: { bankId: idValue(form.bankId) },
  problems: {
    bankId: form.bankId ? '' : 'Bankayı seçin.',
    description: form.description.trim() ? '' : reasonProblem,
  },
});

/** Satış, tahsilat ya da gider olmayan para: BANK_IN ve BANK_OUT. Yetki için bir kasaya bağlıdır. */
function InOutWindow({ type, preset, ...props }) {
  const kind = KINDS[type];
  const entryWindow = useRegisterEntry({
    ...props,
    type,
    extraForm: { bankId: idText(preset?.bankId) },
    formOf: ({ bankId }) => ({ bankId: idText(bankId) }),
    read: readBankMove(kind.reasonProblem),
    addedMessage: kind.added,
    mayBeSavedWarning: MAY_BE_SAVED,
  });
  const { current, locked } = entryWindow;
  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(kind, entryWindow)}
      cancelTitle={kind.cancelTitle}
      cancelNote={current && `${formatTRY(current.amount)} ${kind.cancelled}`}
    >
      <AmountField entryWindow={entryWindow} />
      <BankField entryWindow={entryWindow} label={kind.bankLabel} />
      {!locked && <p className="gunluk-note">{kind.note}</p>}
      <DescriptionField entryWindow={entryWindow} label="Açıklama" />
      <RegisterField entryWindow={entryWindow} label="Mağaza ve kasa" branchId={props.branchId} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}

const TRANSFER = {
  addTitle: 'Virman',
  editTitle: 'Virmanı düzelt',
  lockedTitle: 'Virman kaydı',
};

const formOfTransfer = ({ amount, date, bankId, counterBankId, description }) => ({
  amount: amountText(amount),
  date,
  bankId: idText(bankId),
  counterBankId: idText(counterBankId),
  description: description ?? '',
});

const readTransfer = (today) => (form) => {
  const amount = parseAmount(form.amount);
  return {
    body: {
      type: 'BANK_TRANSFER',
      amount,
      date: form.date,
      bankId: idValue(form.bankId),
      counterBankId: idValue(form.counterBankId),
      description: form.description.trim() || null,
    },
    problems: {
      amount: amountProblem(amount),
      bankId: form.bankId ? '' : 'Paranın çıktığı bankayı seçin.',
      counterBankId: form.counterBankId ? '' : 'Paranın gideceği bankayı seçin.',
      date: form.date && form.date <= today ? '' : 'Bugünü ya da geçmiş bir günü seçin.',
    },
  };
};

/** Yalnızca iki etkin banka varsa karşı banka bellidir. */
const startingBanks = (banks, preset) => {
  const active = banks.filter((bank) => bank.active);
  const from = active.find(({ id }) => id === preset?.bankId);
  const others = active.filter(({ id }) => id !== from?.id);
  return {
    bankId: idText(from?.id),
    counterBankId: from && others.length === 1 ? idText(others[0].id) : '',
  };
};

function TransferBank({ entryWindow, field, label, onPick }) {
  const { setup } = useLedgerSetup();
  const { current, form, problems, tried, locked } = entryWindow;
  const kept = [form[field], idText(current?.[field])];
  return (
    <LedgerField
      label={label}
      as="select"
      value={form[field]}
      onChange={onPick}
      disabled={locked}
      problem={problems[field]}
      showProblem={tried}
    >
      {!form[field] && <option value="">Banka seçin</option>}
      {setup.banks
        .filter(({ id, active }) => active || kept.includes(String(id)))
        .map((bank) => (
          <option key={bank.id} value={bank.id}>
            {itemName(bank)}
          </option>
        ))}
    </LedgerField>
  );
}

/** Bankalar arası virman. Mağazası ve kasası yoktur, yalnızca yönetici girer ve görür. */
function TransferWindow({ entry, date, preset, shownDate, onSaved, onClose, onReload }) {
  const { me, setup } = useLedgerSetup();
  const entryWindow = useEntryWindow({
    entry,
    initialForm: { amount: '', date, description: '', ...startingBanks(setup.banks, preset) },
    formOf: formOfTransfer,
    read: readTransfer(me.today),
    // Tek kaydı okuyan uç yok; kayıt kendi gününde aranır.
    loadEntry: async (id) => {
      const { transfers } = await ledgerApi.day({ date: entryWindow.current.date });
      return transfers.find((saved) => saved.id === id) ?? null;
    },
    addedMessage: 'Virman kaydedildi.',
    mayBeSavedWarning: MAY_BE_SAVED,
    shownDate,
    onSaved,
    onClose,
    onReload,
  });
  const { current, form, change, problems, tried, locked } = entryWindow;

  const swap = () => {
    change('bankId')(form.counterBankId);
    change('counterBankId')(form.bankId);
  };
  // Karşı taraftaki banka seçilirse yer değiştirirler: iki taraf aynı banka olamaz.
  const pick = (field, other) => (value) => {
    if (value === form[other]) swap();
    else change(field)(value);
  };

  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(TRANSFER, entryWindow)}
      cancelTitle="Virmanı iptal et"
      cancelNote={current && `${formatTRY(current.amount)} ilk hesaba geri döner.`}
    >
      <AmountField entryWindow={entryWindow} />
      <div className="gunluk-virman">
        <TransferBank
          entryWindow={entryWindow}
          field="bankId"
          label="Hangi bankadan"
          onPick={pick('bankId', 'counterBankId')}
        />
        <button
          type="button"
          className="btn btn-outline-secondary"
          disabled={locked || (!form.bankId && !form.counterBankId)}
          onClick={swap}
        >
          <i className="fas fa-exchange-alt me-2" aria-hidden="true" />
          Yerlerini değiştir
        </button>
        <TransferBank
          entryWindow={entryWindow}
          field="counterBankId"
          label="Hangi bankaya"
          onPick={pick('counterBankId', 'bankId')}
        />
      </div>
      {!locked && <p className="gunluk-note">Para bir hesaptan ötekine geçer. Satış ya da gider sayılmaz.</p>}
      <DescriptionField entryWindow={entryWindow} />
      <LedgerField
        label="Tarih"
        type="date"
        max={me.today}
        value={form.date}
        onChange={change('date')}
        disabled={locked}
        hint={
          !locked && form.date && form.date < me.today
            ? 'Bugüne değil, seçilen geçmiş güne yazılır.'
            : undefined
        }
        problem={problems.date}
        showProblem={tried}
      />
    </EntryWindow>
  );
}

/**
 * Banka hesabındaki para hareketi: BANK_TRANSFER, BANK_IN, BANK_OUT. Özellikleri EntryModal ile
 * aynıdır; preset.bankId yeni kaydın bankasıdır (virmanda paranın çıktığı).
 */
export default function BankMoveModal(props) {
  const type = props.entry?.type ?? props.type;
  return type === 'BANK_TRANSFER' ? <TransferWindow {...props} /> : <InOutWindow {...props} type={type} />;
}
