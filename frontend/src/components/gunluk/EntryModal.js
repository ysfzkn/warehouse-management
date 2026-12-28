import React from 'react';
import { idText, idValue, useRegisterEntry } from '../../hooks/useRegisterEntry';
import { METHODS } from '../../utils/ledgerMethods';
import { lastRegister, rememberRegister } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import ChoiceField from './ChoiceField';
import {
  AmountField,
  BankField,
  CategoryField,
  DateField,
  DescriptionField,
  RegisterField,
} from './EntryFields';
import EntryWindow from './EntryWindow';

const NO_CHANGE = 'Kasadaki nakit değişmez.';
const KINDS = {
  SALE: {
    addTitle: 'Satış ekle',
    editTitle: 'Satışı düzelt',
    lockedTitle: 'Satış kaydı',
    cancelTitle: 'Satışı iptal et',
    added: 'Satış eklendi.',
    methodLabel: 'Nasıl ödendi',
    methods: METHODS,
    hints: {
      CASH: 'Seçtiğiniz kasadaki nakde eklenir.',
      CARD: 'Banka ödeyene kadar “Bankada bekliyor” görünür.',
      TRANSFER: 'Seçtiğiniz bankadaki hesaba geçmiş sayılır.',
    },
    cancelled: { CASH: 'satış toplamından ve kasadaki nakitten düşer.', OTHER: 'satış toplamından düşer.' },
  },
  EXPENSE: {
    addTitle: 'Gider ekle',
    editTitle: 'Gideri düzelt',
    lockedTitle: 'Gider kaydı',
    cancelTitle: 'Gideri iptal et',
    added: 'Gider eklendi.',
    methodLabel: 'Nereden ödendi',
    methods: { ...METHODS, CASH: 'Kasadan nakit' },
    hints: { CASH: 'Seçtiğiniz kasadaki nakitten düşer.', CARD: NO_CHANGE, TRANSFER: NO_CHANGE },
    cancelled: {
      CASH: 'gider toplamından düşer, kasadaki nakde geri eklenir.',
      OTHER: 'gider toplamından düşer.',
    },
  },
};

const titleOf = (kind, { current, locked }) => {
  if (!current) return kind.addTitle;
  return locked ? kind.lockedTitle : kind.editTitle;
};

const formOf = ({ method, bankId, categoryId }) => ({
  method,
  bankId: idText(bankId),
  categoryId: idText(categoryId),
});

/** Ekranda olmayan alanın önceki seçimi gönderilmez; sunucu kullanılmayan alanı reddeder. */
const reader = (isExpense) => (form) => {
  const needsBank = form.method !== 'CASH';
  return {
    body: {
      method: form.method,
      bankId: needsBank ? idValue(form.bankId) : null,
      categoryId: isExpense ? idValue(form.categoryId) : null,
    },
    problems: {
      bankId: needsBank && !form.bankId ? 'Bankayı seçin.' : '',
      categoryId: isExpense && !form.categoryId ? 'Giderin ne için olduğunu seçin.' : '',
    },
  };
};

/**
 * Satış (SALE) ya da gider (EXPENSE): entry yoksa date gününe yeni kayıt, varsa o kaydın
 * düzeltmesi, iptali ve geçmişi. branchId yeni kaydın kasalarını o mağazayla sınırlar. onReload,
 * sayfadaki veri eskimiş olabileceğinde çağrılır; hata atmamalı ve pencereyi sökmemelidir.
 */
export default function EntryModal({ type: newType, entry, date, branchId, onSaved, onClose, onReload }) {
  const type = entry?.type ?? newType;
  const isExpense = type === 'EXPENSE';
  const kind = KINDS[type];
  const entryWindow = useRegisterEntry({
    type,
    entry,
    date,
    branchId,
    registerId: lastRegister(),
    extraForm: { method: 'CASH', bankId: '', categoryId: '' },
    formOf,
    read: reader(isExpense),
    addedMessage: kind.added,
    mayBeSavedWarning: 'Kayıt yapılmış olabilir. Yeniden girmeden önce günün listesine bakın.',
    onSaved: () => {
      if (!entry) rememberRegister(entryWindow.form.registerId);
      onSaved();
    },
    onClose,
    onReload,
  });
  const { current, form, change, locked } = entryWindow;

  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(kind, entryWindow)}
      cancelTitle={kind.cancelTitle}
      cancelNote={
        current && `${formatTRY(current.amount)} ${kind.cancelled[current.method] ?? kind.cancelled.OTHER}`
      }
    >
      <AmountField entryWindow={entryWindow} />
      {isExpense && <CategoryField entryWindow={entryWindow} label="Ne için" />}
      <ChoiceField
        label={kind.methodLabel}
        options={Object.entries(kind.methods).map(([id, name]) => ({ id, name }))}
        value={form.method}
        onChange={change('method')}
        disabled={locked}
      />
      {form.method !== 'CASH' && <BankField entryWindow={entryWindow} label="Hangi banka" />}
      {!locked && (
        <p className="gunluk-note" aria-live="polite">
          {kind.hints[form.method]}
        </p>
      )}
      <RegisterField entryWindow={entryWindow} label="Mağaza ve kasa" branchId={branchId} />
      <DescriptionField entryWindow={entryWindow} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}
