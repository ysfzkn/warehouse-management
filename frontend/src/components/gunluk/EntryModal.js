import React from 'react';
import { Link } from 'react-router-dom';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { idText, idValue, useRegisterEntry } from '../../hooks/useRegisterEntry';
import { parseAmount } from '../../utils/ledgerAmount';
import { EXPENSE_METHODS, METHODS, SALE_METHODS } from '../../utils/ledgerMethods';
import { openRegisters, rememberPlace } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import ChoiceField from './ChoiceField';
import { customerBody, CustomerFields, customerForm, customerProblem } from './CustomerFields';
import {
  AmountField,
  BankField,
  CategoryField,
  DateField,
  DescriptionField,
  PlaceField,
} from './EntryFields';
import EntryWindow, { titleOf } from './EntryWindow';
import { InstalmentFields, NEW_PLAN, readInstalments } from './InstalmentFields';
import {
  commissionBody,
  CommissionField,
  commissionForm,
  commissionProblem,
  IbanLine,
} from './PaymentFields';

const KINDS = {
  SALE: {
    addTitle: 'Satış ekle',
    editTitle: 'Satışı düzelt',
    lockedTitle: 'Satış kaydı',
    cancelTitle: 'Satışı sil',
    added: 'Satış eklendi.',
    methodLabel: 'Nasıl ödendi',
    methods: SALE_METHODS,
    hints: {
      CASH: 'Seçtiğiniz kasadaki nakde eklenir.',
      CARD: 'Banka ödeyene kadar “Bankada bekliyor” görünür.',
      TRANSFER: 'Seçtiğiniz bankadaki hesaba geçmiş sayılır.',
      INSTALMENT:
        'Tutarın tamamı satış gününün satışına yazılır. Taksitler geldikçe “Taksit tahsil et” ile girilir.',
    },
    cancelled: {
      CASH: 'satış toplamından ve kasadaki nakitten düşer.',
      INSTALMENT: 'satış toplamından düşer. Taksit planı ve satışla birlikte yazılan peşinat da silinir.',
      OTHER: 'satış toplamından düşer.',
    },
  },
  EXPENSE: {
    addTitle: 'Gider ekle',
    editTitle: 'Gideri düzelt',
    lockedTitle: 'Gider kaydı',
    cancelTitle: 'Gideri sil',
    added: 'Gider eklendi.',
    methodLabel: 'Nereden ödendi',
    methods: { ...EXPENSE_METHODS, CASH: 'Kasadan nakit' },
    hints: {
      CASH: 'Seçtiğiniz kasadaki nakitten düşer.',
      CARD: 'Kartla ödenir; kart borcu ayrıca “Ödeme yap” ile girilir.',
      TRANSFER: 'Seçtiğiniz bankadaki hesaptan düşer.',
      BANK: 'Senet, otomatik ödeme gibi. Seçtiğiniz bankadaki hesaptan düşer.',
    },
    cancelled: {
      CASH: 'gider toplamından düşer, kasadaki nakde geri eklenir.',
      OTHER: 'gider toplamından düşer.',
    },
  },
};

/** planned: kayıtlı taksitli satış; ödeme şekli ve planı değişmez. */
const formOf = (entry) => ({
  method: entry.method,
  bankId: idText(entry.bankId),
  categoryId: idText(entry.categoryId),
  planned: entry.method === 'INSTALMENT',
  ...commissionForm(entry),
  ...customerForm(entry),
});

const newForm = ({ method, bankId }) => ({
  method,
  bankId: idText(bankId),
  categoryId: '',
  planned: false,
  commission: '',
  commissionMode: 'RATE',
  ...customerForm(),
  ...NEW_PLAN,
});

const needsBank = ({ method }) => ['CARD', 'TRANSFER', 'BANK'].includes(method);

/** Ekranda olmayan alanın önceki seçimi gönderilmez; sunucu kullanılmayan alanı reddeder. */
const readPayment = (form) => ({
  body: { method: form.method, bankId: needsBank(form) ? idValue(form.bankId) : null },
  problems: { bankId: needsBank(form) && !form.bankId ? 'Bankayı seçin.' : '' },
});

const readExpense = (form) => {
  const { body, problems } = readPayment(form);
  return {
    body: { ...body, categoryId: idValue(form.categoryId) },
    problems: { ...problems, categoryId: form.categoryId ? '' : 'Giderin ne için olduğunu seçin.' },
  };
};

const readSale = (form) => {
  const { body, problems } = readPayment(form);
  const amount = parseAmount(form.amount);
  const instalment = form.method === 'INSTALMENT';
  const plan = instalment && !form.planned ? readInstalments(form) : null;
  return {
    body: {
      ...body,
      categoryId: null,
      expectedCommission: commissionBody(form, amount),
      ...customerBody(form),
      ...plan?.body,
    },
    problems: {
      ...problems,
      commission: commissionProblem(form, amount),
      customerName: instalment ? customerProblem(form) : '',
      ...plan?.problems,
    },
  };
};

/** Kayıtlı taksitli satışın neden düzeltilemediği ve planının yeri. */
function PlanNote({ planId, onLeave }) {
  return (
    <p className="gunluk-note">
      Taksitler bu tutara göre yazıldığı için taksitli satışın tutarı ve ödeme şekli değiştirilemez. Yanlışsa
      kaydı silip yeniden girin.{' '}
      <Link to={`/gunluk/taksitler?plan=${planId}`} onClick={onLeave}>
        Taksit planını açın
      </Link>
    </p>
  );
}

function PaymentChoice({ entryWindow, kind, isExpense }) {
  const { current, form, change, locked } = entryWindow;
  // Kayıtlı satış taksitliye çevrilemez.
  const methods = current && !isExpense ? METHODS : kind.methods;
  const options = Object.entries(methods).map(([id, name]) => ({ id, name }));
  return (
    <>
      <ChoiceField
        label={kind.methodLabel}
        columns={options.length}
        options={options}
        value={form.method}
        onChange={change('method')}
        disabled={locked}
      />
      {needsBank(form) && <BankField entryWindow={entryWindow} label="Hangi banka" />}
      {!isExpense && form.method === 'CARD' && <CommissionField entryWindow={entryWindow} />}
      {!isExpense && form.method === 'TRANSFER' && <IbanLine bankId={form.bankId} />}
      {form.method === 'INSTALMENT' && <InstalmentFields entryWindow={entryWindow} />}
    </>
  );
}

/**
 * Satış (SALE) ya da gider (EXPENSE): entry yoksa date gününe yeni kayıt, varsa o kaydın
 * düzeltmesi, iptali ve geçmişi. branchId yeni kaydın kasalarını o mağazayla sınırlar.
 * closedDay ve shownDate sayfadaki günü anlatır (useRegisterEntry, useEntryWindow). onReload,
 * sayfadaki veri eskimiş olabileceğinde çağrılır; hata atmamalı ve pencereyi sökmemelidir.
 * preset: yeni kaydın ilk ödeme şekli ve bankası, { method, bankId }.
 */
export default function EntryModal({
  type: newType,
  entry,
  date,
  branchId,
  registerId,
  closedDay,
  shownDate,
  preset,
  onSaved,
  onClose,
  onReload,
}) {
  const type = entry?.type ?? newType;
  const isExpense = type === 'EXPENSE';
  const kind = KINDS[type];
  const data = useLedgerSetup();
  // Kasaların günü kapandıysa pencere, girilemeyecek nakitle açılmasın.
  const cashless = isExpense ? 'BANK' : 'CARD';
  const method = openRegisters({ ...data, date, branchId, closedDay }).length ? 'CASH' : cashless;
  const entryWindow = useRegisterEntry({
    type,
    entry,
    date,
    branchId,
    registerId,
    closedDay,
    shownDate,
    extraForm: newForm({ method, ...preset }),
    formOf,
    read: isExpense ? readExpense : readSale,
    addedMessage: kind.added,
    mayBeSavedWarning: 'Kayıt yapılmış olabilir. Yeniden girmeden önce günün listesine bakın.',
    onSaved: () => {
      if (!entry) rememberPlace(entryWindow);
      onSaved();
    },
    onClose,
    onReload,
  });
  const { current, form, locked } = entryWindow;

  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(kind, entryWindow)}
      cancelTitle={kind.cancelTitle}
      cancelNote={
        current && `${formatTRY(current.amount)} ${kind.cancelled[current.method] ?? kind.cancelled.OTHER}`
      }
    >
      <AmountField entryWindow={form.planned ? { ...entryWindow, locked: true } : entryWindow} />
      {isExpense && <CategoryField entryWindow={entryWindow} label="Ne için" />}
      {form.planned ? (
        <PlanNote planId={current.id} onLeave={entryWindow.close} />
      ) : (
        <PaymentChoice entryWindow={entryWindow} kind={kind} isExpense={isExpense} />
      )}
      {!locked && !form.planned && (
        <p className="gunluk-note" aria-live="polite">
          {kind.hints[form.method]}
        </p>
      )}
      {!isExpense && <CustomerFields entryWindow={entryWindow} required={form.method === 'INSTALMENT'} />}
      <PlaceField entryWindow={entryWindow} branchId={branchId} />
      <DescriptionField entryWindow={entryWindow} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}
