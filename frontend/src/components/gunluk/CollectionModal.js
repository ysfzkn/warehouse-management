import React, { useEffect, useState } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { usePlansDetail } from '../../hooks/usePlansDetail';
import { idText, idValue, useRegisterEntry } from '../../hooks/useRegisterEntry';
import '../../pages/gunluk/gunluk-taksit.css';
import { formatIsoDateTr } from '../../utils/date';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { isUnplanned } from '../../utils/ledgerEntryTexts';
import { COLLECTION_PLACES } from '../../utils/ledgerMethods';
import { planTitle } from '../../utils/ledgerPlans';
import { openRegisters, rememberPlace } from '../../utils/ledgerRegisters';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import ChoiceField from './ChoiceField';
import { customerBody, CustomerFields, customerForm, customerProblem } from './CustomerFields';
import { AmountField, BankField, DateField, DescriptionField, PlaceField } from './EntryFields';
import EntryWindow, { titleOf } from './EntryWindow';
import {
  CommissionField,
  commissionBody,
  commissionForm,
  commissionProblem,
  IbanLine,
} from './PaymentFields';
import PlanPicker from './PlanPicker';

const TYPE = 'INSTALMENT_COLLECTION';
const TITLES = {
  addTitle: 'Tahsilat ekle',
  editTitle: 'Tahsilatı düzelt',
  lockedTitle: 'Tahsilat kaydı',
};
/** Yeni tahsilat neyin parası: plansız müşteri ödemesi ya da açık bir taksit planının ödemesi. */
const KINDS = [
  { id: 'CUSTOMER', name: 'Müşteri ödemesi' },
  { id: 'PLAN', name: 'Taksit ödemesi' },
];
/** Plansız tahsilat silinince tutarın düştüğü yer. */
const TAKEN_FROM = {
  CASH: 'kasadaki nakitten düşer.',
  CARD: 'bankada bekleyen paradan düşer.',
  TRANSFER: 'banka hesabından düşer.',
};
const HINTS = {
  CASH: 'Seçtiğiniz kasadaki nakde eklenir.',
  CARD: 'Banka ödeyene kadar “Bankada bekliyor” görünür.',
  TRANSFER: 'Seçtiğiniz bankadaki hesaba geçmiş sayılır.',
};
const NO_COMMISSION = { commission: '', commissionMode: 'RATE' };

const nextDueText = ({ nextDueAmount }) => (nextDueAmount ? amountText(nextDueAmount) : '');

const formOf = (entry) => ({
  method: entry.method,
  bankId: idText(entry.bankId),
  ...commissionForm(entry),
  ...customerForm(entry),
});

/** plan: PlanRowDto, henüz bilinmiyorsa null; most: bu kayıtla alınabilecek en fazla tutar. unplanned:
 * planı yok, müşterisi pencerede yazılır. */
const reader =
  ({ planId, plan, most, unplanned }) =>
  (form) => {
    const amount = parseAmount(form.amount);
    const needsBank = form.method !== 'CASH';
    // useRegisterEntry'nin kendi tutar ve tarih denetimi yalnızca buradaki sorun varsa değişir.
    const problems = {
      bankId: needsBank && !form.bankId ? 'Bankayı seçin.' : '',
      commission: commissionProblem(form, amount),
    };
    if (unplanned) problems.customerName = customerProblem(form);
    if (plan && amount > most) {
      problems.amount =
        most > 0
          ? `Kalandan fazlası alınamaz. En çok ${formatTRY(most)} yazın.`
          : 'Bu planın tamamı ödenmiş, tahsilat girilemez.';
    }
    if (plan && form.date && form.date < plan.date) {
      problems.date = `Plan ${formatIsoDateTr(plan.date)} tarihli. O günü ya da sonrasını seçin.`;
    }
    return {
      body: {
        planId,
        method: form.method,
        bankId: needsBank ? idValue(form.bankId) : null,
        expectedCommission: commissionBody(form, amount),
        ...(unplanned && customerBody(form)),
      },
      problems,
    };
  };

function PlanSummary({ plan, onChangePlan }) {
  return (
    <div className="taksit-summary">
      <div className="gunluk-grow">
        <b>{plan.customerName}</b>
        <span className="gunluk-muted gunluk-under">{planTitle(plan)}</span>
        <span className="gunluk-muted gunluk-under">
          {formatTRY(plan.total)} tutarın {formatTRY(plan.collected)} kadarı ödendi
        </span>
      </div>
      {onChangePlan && (
        <button type="button" className="btn btn-link gunluk-row-btn" onClick={onChangePlan}>
          Başka plan seç
        </button>
      )}
    </div>
  );
}

function QuickAmounts({ choices, amount, onPick }) {
  return (
    <div className="gunluk-chips" role="group" aria-label="Hazır tutarlar">
      {choices.map(([label, value]) => (
        <button
          key={label}
          type="button"
          className="gunluk-chip"
          aria-pressed={amount === value}
          onClick={() => onPick(amountText(value))}
        >
          {label} <span className="gunluk-num">{formatTRY(value)}</span>
        </button>
      ))}
    </div>
  );
}

function Remaining({ most, amount }) {
  const left = sumAmounts([most, -(amount ?? 0)]);
  return (
    <p className={left < 0 ? 'gunluk-error' : 'taksit-left'} aria-live="polite">
      {left < 0 ? (
        <>Kalandan {formatTRY(-left)} fazla.</>
      ) : (
        <>
          Kalan <b className="gunluk-num">{formatTRY(left)}</b>
          {left === 0 && ', plan tamamlanır.'}
        </>
      )}
    </p>
  );
}

/** Kayıtlı tahsilatın planı yoksa sebebi. Görülmeyen planın kimliği hiç gelmez. */
const noPlanText = (saved, { data, stale, refreshing }) => {
  if (!saved.planId) return 'Bu tahsilatın taksit planını görme yetkiniz yok.';
  return data && !data.plan && !stale && !refreshing
    ? 'Bu tahsilatın taksit planı silinmiş ya da artık görme yetkiniz yok.'
    : 'Taksit planı yükleniyor…';
};

/**
 * Tahsilat: müşteriden alınan, satışa eklenmeyen para. plan (PlanRowDto) verilirse o planın taksitidir;
 * verilmezse kişi plansız müşteri ödemesi girer ya da "Taksit ödemesi"yle açık bir plan seçer.
 * entry varsa o tahsilatın düzeltmesi, iptali ve geçmişidir, planı kimliğinden okunur. preset:
 * { method, bankId } yeni kaydın ilk değerleri. Kalanı kapatan kuruşu da sunucu denetler.
 */
export default function CollectionModal({
  entry,
  plan: givenPlan,
  preset,
  onSaved,
  onReload,
  ...windowProps
}) {
  const data = useLedgerSetup();
  const [picked, setPicked] = useState(givenPlan ?? null);
  const [kind, setKind] = useState(givenPlan ? 'PLAN' : 'CUSTOMER');
  const [saved, setSaved] = useState(entry);
  const unplanned = saved ? isUnplanned(saved) : kind === 'CUSTOMER';
  const detail = usePlansDetail(saved?.planId, saved && `${saved.id} ${saved.version}`);
  const savedPlan = detail.stale ? null : detail.data?.plan;

  const plan = saved ? (savedPlan?.row ?? null) : picked;
  // Düzeltilen tahsilatın kendisi plandaki ödenenin içindedir; yerine yazılacağı için geri eklenir.
  const own = saved && (savedPlan?.collections.find(({ id }) => id === saved.id) ?? saved).amount;
  const most = plan && sumAmounts([plan.remaining, own ?? 0]);

  /** Bu arada başkası tahsilat girmiş olabilir; kalan güncellenir, yazılan tutar yerinde kalır. */
  const refreshPicked = async (code) => {
    if (code !== 'LEDGER_001') onReload(); // Kapalı günde useEntryWindow yeniler.
    if (!picked) return;
    const { planId } = picked;
    try {
      const { row } = await ledgerApi.plan(planId);
      setPicked((now) => (now?.planId === planId ? row : now));
    } catch {
      // Sunucunun ret sebebi pencerede duruyor.
    }
  };

  const entryWindow = useRegisterEntry({
    ...windowProps,
    type: TYPE,
    entry,
    onReload,
    onCreateRefused: refreshPicked,
    extraForm: {
      amount: picked ? nextDueText(picked) : '',
      method: preset?.method ?? (openRegisters({ ...data, ...windowProps }).length ? 'CASH' : 'CARD'),
      bankId: idText(preset?.bankId),
      ...NO_COMMISSION,
      ...customerForm(),
    },
    formOf,
    read: reader({ planId: saved?.planId ?? picked?.planId ?? null, plan, most, unplanned }),
    addedMessage: 'Tahsilat kaydedildi.',
    mayBeSavedWarning: 'Tahsilat kaydedilmiş olabilir. Yeniden girmeden önce son tahsilatlara bakın.',
    onSaved: () => {
      if (!entry) rememberPlace(entryWindow);
      onSaved();
    },
  });
  const { current, form, change, locked } = entryWindow;
  // Yanıtı kaybolan ekleme sonradan kayıtlı çıkabilir; düzeltme yüklenince de planı yeniden okunur.
  useEffect(() => {
    setSaved(current);
  }, [current]);

  const choosePlan = (next) => {
    setPicked(next);
    // Plandan önce yazılan tutar alınan paradır, taksitinkiyle değişmesin.
    if (!next || !form.amount.trim()) change('amount')(next ? nextDueText(next) : '');
    change('commissionTyped')(false); // Önceki planın tutarı için yazılan net, yeni planda komisyonu şişirirdi.
  };
  // Plan seçilince kalkar; geri dönmek "Başka plan seç"ledir.
  const kindField = !saved && !picked && (
    <ChoiceField label="Ne için" options={KINDS} value={kind} onChange={setKind} columns={2} />
  );
  if (!saved && !unplanned && !picked) {
    return (
      <EntryWindow entryWindow={{ ...entryWindow, submit: undefined }} title="Hangi taksit ödendi?">
        {kindField}
        <PlanPicker onPick={choosePlan} />
      </EntryWindow>
    );
  }

  const amount = parseAmount(form.amount);
  const all = ['Kalanın tamamı', most];
  const place = (
    <PlaceField entryWindow={entryWindow} branchId={windowProps.branchId} registerLabel="Hangi kasa" />
  );
  const choices = !saved && plan?.nextDueAmount < most ? [['Bu taksit', plan.nextDueAmount], all] : [all];
  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(TITLES, entryWindow)}
      cancelTitle="Tahsilatı sil"
      cancelNote={
        current &&
        (unplanned
          ? `${formatTRY(current.amount)} ${TAKEN_FROM[current.method]}`
          : `${formatTRY(current.amount)} planın kalanına geri eklenir` +
            (current.method === 'CASH' ? ' ve kasadaki nakitten düşer.' : '.'))
      }
    >
      {plan && (
        <PlanSummary plan={plan} onChangePlan={!saved && !givenPlan ? () => choosePlan(null) : undefined} />
      )}
      {!unplanned && !plan && detail.error && (
        <div className="gunluk-bar gunluk-muted" role="alert">
          Taksit planı okunamadı. {detail.error}
          <button type="button" className="btn btn-outline-secondary" onClick={detail.reload}>
            Yeniden dene
          </button>
        </div>
      )}
      {!unplanned && !plan && !detail.error && (
        <p className="gunluk-muted" role="status">
          {noPlanText(saved, detail)}
        </p>
      )}
      <AmountField entryWindow={entryWindow} />
      {kindField}
      {plan && !locked && most > 0 && (
        <>
          <QuickAmounts choices={choices} amount={amount} onPick={change('amount')} />
          <Remaining most={most} amount={amount} />
        </>
      )}
      {unplanned && <CustomerFields entryWindow={entryWindow} required />}
      <ChoiceField
        label="Nereye girdi"
        options={Object.entries(COLLECTION_PLACES).map(([id, name]) => ({ id, name }))}
        value={form.method}
        onChange={change('method')}
        disabled={locked}
      />
      {form.method === 'CASH' && place}
      {form.method !== 'CASH' && <BankField entryWindow={entryWindow} label="Hangi banka" />}
      {form.method === 'CARD' && <CommissionField entryWindow={entryWindow} />}
      {form.method === 'TRANSFER' && <IbanLine bankId={form.bankId} />}
      {!locked && (
        <p className="gunluk-note" aria-live="polite">
          {HINTS[form.method]} Satış toplamına eklenmez.
        </p>
      )}
      {form.method !== 'CASH' && place}
      <DescriptionField entryWindow={entryWindow} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}
