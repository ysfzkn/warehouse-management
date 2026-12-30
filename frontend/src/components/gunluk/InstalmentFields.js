import React, { useId } from 'react';
import { usePlansOpen } from '../../hooks/usePlansOpen';
import { idValue } from '../../hooks/useRegisterEntry';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr, isRealDay, shiftIsoDate } from '../../utils/date';
import { parseAmount } from '../../utils/ledgerAmount';
import { addMonths, MAX_INSTALMENTS, splitInstalments } from '../../utils/ledgerInstalments';
import { METHODS } from '../../utils/ledgerMethods';
import { checkPlan, instalmentsOf, moveDueDate, planRowsOf } from '../../utils/ledgerPlans';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import ChoiceField from './ChoiceField';
import { BankField } from './EntryFields';
import LedgerField from './LedgerField';
import { CommissionField, commissionBody, commissionProblem, IbanLine } from './PaymentFields';
import PlanEditor from './PlanEditor';

/** Taksitli satışın peşinatı ve planı. Kişi plana dokunmadıkça plan tutar, sayı ve ilk vadeden doğar. */

const OTHER = 'OTHER';
const COUNTS = ['2', '3', '6', '9', '12'].map((id) => ({ id, name: id }));

/** firstDue null: satıştan bir ay sonra. plan null: eşit bölünür; dizi: kişinin düzelttiği satırlar. */
export const NEW_PLAN = {
  down: '',
  downMethod: 'CASH',
  downBankId: '',
  downCommission: '',
  downCommissionMode: 'RATE',
  count: '',
  otherCount: false,
  firstDue: null,
  plan: null,
};

const DOWN_FIELDS = {
  method: 'downMethod',
  bankId: 'downBankId',
  amount: 'down',
  commission: 'downCommission',
  commissionMode: 'downCommissionMode',
  commissionTyped: 'downCommissionTyped',
};

/** Peşinatı kendi başına bir tahsilat gibi gösterir; ödeme alanları böylece ortak kalır. */
const downFormOf = (form) =>
  Object.fromEntries(Object.entries(DOWN_FIELDS).map(([field, name]) => [field, form[name]]));

const readPlan = (form) => {
  const amount = parseAmount(form.amount);
  const down = form.down.trim() ? parseAmount(form.down) : 0;
  const left = amount > 0 && down !== null ? sumAmounts([amount, -down]) : null;
  const count = /^\d{1,3}$/.test(form.count) ? Number(form.count) : 0;
  const nextMonth = isRealDay(form.date) ? addMonths(form.date, 1) : '';
  const firstDue = form.plan ? form.plan[0].dueDate : (form.firstDue ?? nextMonth);
  const countable = count >= 1 && count <= MAX_INSTALMENTS;
  const rows =
    form.plan ??
    (left > 0 && countable && isRealDay(firstDue) ? planRowsOf(splitInstalments(left, count, firstDue)) : []);
  // Peşinat, planın satış günündeki satırıdır; taksit onunla aynı güne düşemez.
  const notBefore = down > 0 && isRealDay(form.date) ? shiftIsoDate(form.date, 1) : form.date;
  return { amount, down, left, countable, firstDue, rows, notBefore };
};

const firstDueProblem = ({ firstDue, notBefore, down }) => {
  if (!isRealDay(firstDue)) return 'İlk taksitin vadesini seçin.';
  if (firstDue >= notBefore) return '';
  return down > 0
    ? 'İlk vade, peşinatın alındığı günden sonra olmalı.'
    : 'İlk vade satış gününden önce olamaz.';
};

const downProblem = ({ down, left }) => {
  if (down === null) return 'Peşinatı sayı olarak yazın, yoksa boş bırakın.';
  return left !== null && left <= 0
    ? 'Peşinat tutardan küçük olmalı. Tamamı ödendiyse başka bir ödeme şekli seçin.'
    : '';
};

/** Planın kısa sorunu, yoksa boş metin. left: taksitlerin tutması gereken toplam. */
export const planProblem = ({ rows, left, notBefore }) => {
  if (!rows.length || !(left > 0)) return '';
  const { any, difference } = checkPlan(rows, left, notBefore);
  if (!any) return '';
  if (!difference) return 'Plandaki işaretli vade ve tutarları düzeltin.';
  const side = difference > 0 ? 'fazla' : 'eksik';
  return `Taksitlerin toplamı ${formatTRY(left)} olmalı, ${formatTRY(Math.abs(difference))} ${side}.`;
};

/** İsteğin peşinat ve taksitleri ile alanların sorunları. */
export const readInstalments = (form) => {
  const plan = readPlan(form);
  const { down, countable, rows } = plan;
  const downForm = downFormOf(form);
  const needsBank = down > 0 && form.downMethod !== 'CASH';
  return {
    body: {
      downPayment:
        down > 0
          ? {
              amount: down,
              method: form.downMethod,
              bankId: needsBank ? idValue(form.downBankId) : null,
              expectedCommission: commissionBody(downForm, down),
            }
          : null,
      instalments: instalmentsOf(rows),
    },
    problems: {
      down: downProblem(plan),
      downBankId: needsBank && !form.downBankId ? 'Peşinatın yattığı bankayı seçin.' : '',
      downCommission: down > 0 ? commissionProblem(downForm, down) : '',
      count: countable
        ? ''
        : form.otherCount
          ? `Taksit sayısını 1 ile ${MAX_INSTALMENTS} arasında yazın.`
          : 'Taksit sayısını seçin.',
      firstDue: firstDueProblem(plan),
      plan: planProblem(plan),
    },
  };
};

/** "5 taksit, ayda ₺2.000,00, ilk vade 30 Oca"; vade uzaksa yılı da yazar. */
export const planSummary = (rows, today) => {
  const amounts = rows.map(({ amount }) => parseAmount(amount));
  const [first] = rows;
  const last = amounts[amounts.length - 1];
  const equal = amounts.slice(0, -1).every((amount) => amount === amounts[0]);
  // Eşit bölmede yalnızca artan kuruş son taksite kalır.
  const cents = equal && Math.abs(last - amounts[0]) < 1;
  let pay = `toplam ${formatTRY(sumAmounts(amounts))}`;
  if (rows.length === 1) pay = formatTRY(last);
  else if (cents) pay = `ayda ${formatTRY(amounts[0])}`;
  const lastOne = cents && last !== amounts[0] ? ` (son taksit ${formatTRY(last)})` : '';
  const near = first.dueDate < addMonths(today, 11) && first.dueDate > addMonths(today, -11);
  const day = formatShortDayTr(first.dueDate, near ? first.dueDate : today);
  return `${rows.length} taksit, ${pay}${lastOne}, ilk vade ${day}`;
};

function DownPayment({ entryWindow }) {
  const { form, change, problems, tried } = entryWindow;
  const down = {
    form: downFormOf(form),
    change: (field) => change(DOWN_FIELDS[field]),
    problems: { bankId: problems.downBankId, commission: problems.downCommission },
    tried,
  };
  return (
    <>
      <LedgerField
        label="Peşinat (₺, yoksa boş bırakın)"
        inputMode="decimal"
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-num"
        value={form.down}
        onChange={change('down')}
        problem={problems.down}
        showProblem={tried}
      />
      {parseAmount(form.down) > 0 && (
        <>
          <ChoiceField
            label="Peşinat nasıl ödendi"
            options={Object.entries(METHODS).map(([id, name]) => ({ id, name }))}
            value={form.downMethod}
            onChange={change('downMethod')}
          />
          {form.downMethod !== 'CASH' && <BankField entryWindow={down} label="Peşinat hangi bankada" />}
          {form.downMethod === 'CARD' && <CommissionField entryWindow={down} />}
          {form.downMethod === 'TRANSFER' && <IbanLine bankId={form.downBankId} />}
        </>
      )}
    </>
  );
}

/**
 * Planın özeti ve açılıp kapanan düzenlemesi. opened: usePlansOpen sonucu; edited: satırlar elle
 * düzeltilmiş; onChange(satırlar), null eşit bölünmüş plana döndürür. Kalanı PlanEditor'ünkidir.
 */
export function PlanBox({ rows, total, notBefore, problem, edited, tried, opened, onChange }) {
  const { me } = useLedgerSetup();
  const listId = useId();
  const [open, setOpen] = opened;
  return (
    <div className="gunluk-plan-box">
      <p aria-live="polite">{problem ? `${rows.length} taksit` : <b>{planSummary(rows, me.today)}</b>}</p>
      <div className="gunluk-bar">
        <button
          type="button"
          className="btn btn-link gunluk-row-btn gunluk-plan-toggle"
          aria-expanded={open}
          aria-controls={listId}
          onClick={() => setOpen(!open)}
        >
          <i className={`fas fa-chevron-${open ? 'up' : 'down'} me-2`} aria-hidden="true" />
          {open ? 'Planı gizle' : 'Planı gör ve düzenle'}
        </button>
        {edited && (
          <button type="button" className="btn btn-link gunluk-row-btn" onClick={() => onChange(null)}>
            Yeniden eşit böl
          </button>
        )}
      </div>
      <div id={listId}>
        {open && (
          <PlanEditor
            rows={rows}
            total={total}
            check={checkPlan(rows, total, notBefore)}
            onChange={onChange}
            showProblems={edited || tried}
          />
        )}
      </div>
      {/* Açık planda toplamın altında zaten yazar. */}
      {!open && edited && problem && (
        <p className="gunluk-error" role="status">
          {problem}
        </p>
      )}
    </div>
  );
}

/** Peşinat, taksit sayısı, ilk vade ve plan. form, NEW_PLAN alanlarını taşır. */
export function InstalmentFields({ entryWindow }) {
  const { form, change, problems, tried } = entryWindow;
  const { firstDue, rows, left, notBefore } = readPlan(form);
  const opened = usePlansOpen(entryWindow);

  const setCount = (count) => {
    change('firstDue')(form.plan ? firstDue : form.firstDue);
    change('plan')(null);
    change('count')(count);
  };
  const pickCount = (id) => {
    change('otherCount')(id === OTHER);
    setCount(id === OTHER ? '' : id);
  };
  return (
    <>
      <DownPayment entryWindow={entryWindow} />
      <ChoiceField
        label="Kaç taksit"
        columns={6}
        options={[...COUNTS, { id: OTHER, name: 'Diğer' }]}
        value={form.otherCount ? OTHER : form.count}
        onChange={pickCount}
        problem={form.otherCount ? '' : problems.count}
        showProblem={tried}
      />
      <div className="gunluk-pair">
        {form.otherCount && (
          <LedgerField
            label="Taksit sayısı"
            inputMode="numeric"
            autoComplete="off"
            maxLength={2}
            value={form.count}
            onChange={setCount}
            problem={problems.count}
            showProblem={tried}
          />
        )}
        <LedgerField
          label="İlk vade"
          type="date"
          value={firstDue}
          onChange={(date) =>
            form.plan ? change('plan')(moveDueDate(form.plan, 0, date, true)) : change('firstDue')(date)
          }
          problem={problems.firstDue}
          showProblem={tried}
        />
      </div>
      {rows.length > 0 && left > 0 && (
        <PlanBox
          rows={rows}
          total={left}
          notBefore={notBefore}
          problem={problems.plan}
          edited={!!form.plan}
          tried={tried}
          opened={opened}
          onChange={change('plan')}
        />
      )}
    </>
  );
}
