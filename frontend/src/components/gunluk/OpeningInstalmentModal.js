import React from 'react';
import { usePlansDetail } from '../../hooks/usePlansDetail';
import { usePlansOpen } from '../../hooks/usePlansOpen';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useRegisterEntry } from '../../hooks/useRegisterEntry';
import '../../pages/gunluk/gunluk-taksit.css';
import { isRealDay } from '../../utils/date';
import { parseAmount } from '../../utils/ledgerAmount';
import { addMonths, MAX_INSTALMENTS, splitInstalments } from '../../utils/ledgerInstalments';
import { instalmentsOf, planRowsOf } from '../../utils/ledgerPlans';
import { allRegisters } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import { customerBody, CustomerFields, customerForm, customerProblem } from './CustomerFields';
import { AmountField, DateField, DescriptionField, RegisterField } from './EntryFields';
import EntryWindow, { titleOf } from './EntryWindow';
import { PlanBox, planProblem } from './InstalmentFields';
import LedgerField from './LedgerField';

const TYPE = 'OPENING_INSTALMENT';
const TITLES = {
  addTitle: 'Devreden taksit ekle',
  editTitle: 'Devreden taksiti düzelt',
  lockedTitle: 'Devreden taksit kaydı',
};

const countOf = ({ count }) => {
  const value = /^\d{1,2}$/.test(count.trim()) ? Number(count) : 0;
  return value >= 1 && value <= MAX_INSTALMENTS ? value : null;
};

/** Elle düzenlenen satırlar, yoksa tutar, sayı ve ilk vadeden hesaplananlar; henüz hesaplanamıyorsa boş. */
const rowsOf = (form) => {
  if (form.rows) return form.rows;
  const amount = parseAmount(form.amount);
  const count = countOf(form);
  // Taksit başına en az bir kuruş düşmeli.
  if (!count || !isRealDay(form.firstDue) || !(amount * 100 >= count)) return [];
  return planRowsOf(splitInstalments(amount, count, form.firstDue));
};

/** Kayıtlı planın tutarı ve taksitleri burada değişmez; vadeler plan penceresinden değiştirilir. */
const reader = (registers) => (form) => {
  const isNew = 'count' in form;
  const rows = isNew ? rowsOf(form) : [];
  const register = registers.find(({ id }) => String(id) === form.registerId);
  const problems = { customerName: customerProblem(form) };
  if (isNew) {
    problems.count = countOf(form) ? '' : `Kalan taksit sayısını yazın, 1 ile ${MAX_INSTALMENTS} arasında.`;
    if (!problems.count && !rows.length && parseAmount(form.amount) > 0 && isRealDay(form.firstDue)) {
      problems.count = 'Tutar bu kadar taksite bölünemez.';
    }
    problems.firstDue = isRealDay(form.firstDue) ? '' : 'İlk vadeyi seçin.';
    problems.plan = planProblem({ rows, left: parseAmount(form.amount) });
  }
  if (register && register.level !== 'MANAGE') {
    problems.registerId = 'Devreden taksiti yalnızca mağazayı yöneten kişi girer. Başka kasa seçin.';
  }
  return {
    body: { ...customerBody(form), ...(isNew && { instalments: instalmentsOf(rows) }) },
    problems,
  };
};

function NewPlanFields({ entryWindow }) {
  const { form, change, problems, tried } = entryWindow;
  const rows = rowsOf(form);
  const opened = usePlansOpen(entryWindow);
  /** Sayı ya da ilk vade değişince elle düzenlenen taksitler yeniden hesaplanır. */
  const recalculate = (field) => (value) => {
    change(field)(value);
    change('rows')(null);
  };
  return (
    <>
      <div className="taksit-pair">
        <LedgerField
          label="Kalan taksit sayısı"
          inputMode="numeric"
          maxLength={2}
          autoComplete="off"
          value={form.count}
          onChange={recalculate('count')}
          problem={problems.count}
          showProblem={tried}
        />
        <LedgerField
          label="İlk vade"
          type="date"
          value={form.firstDue}
          onChange={recalculate('firstDue')}
          hint="Vadesi geçmişse geçmiş bir gün seçebilirsiniz."
          problem={problems.firstDue}
          showProblem={tried}
        />
      </div>
      {rows.length > 0 && (
        <PlanBox
          rows={rows}
          total={parseAmount(form.amount)}
          problem={problems.plan}
          edited={!!form.rows}
          tried={tried}
          opened={opened}
          onChange={change('rows')}
        />
      )}
    </>
  );
}

function SavedPlan({ planId, version }) {
  const { data, error } = usePlansDetail(planId, version);
  const row = data?.plan?.row;
  return (
    <p className="gunluk-muted">
      {row && `${row.paidCount}/${row.instalmentCount} taksit ödendi, kalan ${formatTRY(row.remaining)}. `}
      {error && `Taksitler okunamadı. ${error} `}
      Tutar değiştirilemez; yanlışsa kaydı iptal edip yeniden girin. Vadeler Taksitler ekranındaki planın
      penceresinden değiştirilir.
    </p>
  );
}

/**
 * Devreden taksit: Günlük'ten önce yapılmış taksitli satıştan kalan alacak. Mağazasını yöneten girer,
 * satış sayılmaz. entry varsa o kaydın düzeltmesi, iptali ve geçmişidir.
 */
export default function OpeningInstalmentModal({ entry, ...windowProps }) {
  const { me, setup } = useLedgerSetup();
  const entryWindow = useRegisterEntry({
    ...windowProps,
    type: TYPE,
    entry,
    extraForm: {
      ...customerForm(),
      count: '',
      firstDue: windowProps.date ? addMonths(windowProps.date, 1) : '',
      rows: null,
    },
    formOf: customerForm,
    read: reader(allRegisters({ me, setup })),
    addedMessage: 'Devreden taksit eklendi.',
    mayBeSavedWarning:
      'Devreden taksit kaydedilmiş olabilir. Yeniden girmeden önce Taksitler listesine bakın.',
  });
  const { current, change, locked } = entryWindow;
  /** Tutar değişince elle düzenlenen taksitler yeniden hesaplanır. */
  const changeAmount = (field) => (value) => {
    change(field)(value);
    change('rows')(null);
  };

  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(TITLES, entryWindow)}
      cancelTitle="Devreden taksiti iptal et"
      cancelNote={current && `${formatTRY(current.amount)} toplam alacaktan düşer, planı listeden kalkar.`}
    >
      {!current && (
        <p className="gunluk-note">
          Günlük’ten önce yaptığınız taksitli satıştan kalan alacak içindir. Satış sayılmaz, kasadaki nakit
          değişmez.
        </p>
      )}
      <AmountField
        entryWindow={!current ? { ...entryWindow, change: changeAmount } : { ...entryWindow, locked: true }}
      />
      <CustomerFields entryWindow={entryWindow} required />
      <DescriptionField entryWindow={entryWindow} label="Ne satıldı (isteğe bağlı)" />
      {!current && <NewPlanFields entryWindow={entryWindow} />}
      {current && !locked && <SavedPlan planId={current.id} version={current.version} />}
      <RegisterField entryWindow={entryWindow} label="Mağaza ve kasa" branchId={windowProps.branchId} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}
