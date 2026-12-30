import React, { useEffect, useState } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { usePlansDetail } from '../../hooks/usePlansDetail';
import { idText, idValue, useRegisterEntry } from '../../hooks/useRegisterEntry';
import '../../pages/gunluk/gunluk-taksit.css';
import { formatIsoDateTr } from '../../utils/date';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { METHODS } from '../../utils/ledgerMethods';
import { planTitle } from '../../utils/ledgerPlans';
import { openRegisters, rememberPlace } from '../../utils/ledgerRegisters';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import ChoiceField from './ChoiceField';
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
  addTitle: 'Taksit tahsil et',
  editTitle: 'Tahsilatı düzelt',
  lockedTitle: 'Tahsilat kaydı',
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
});

/** plan: PlanRowDto, henüz bilinmiyorsa null; most: bu kayıtla alınabilecek en fazla tutar. */
const reader = (planId, plan, most) => (form) => {
  const amount = parseAmount(form.amount);
  const needsBank = form.method !== 'CASH';
  // useRegisterEntry'nin kendi tutar ve tarih denetimi yalnızca buradaki sorun varsa değişir.
  const problems = {
    bankId: needsBank && !form.bankId ? 'Bankayı seçin.' : '',
    commission: commissionProblem(form, amount),
  };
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
 * Taksit tahsilatı. plan (PlanRowDto) verilirse o plana; verilmezse önce açık plan aranıp seçilir.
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
  const [saved, setSaved] = useState(entry);
  const detail = usePlansDetail(saved?.planId, saved && `${saved.id} ${saved.version}`);
  const savedPlan = detail.stale ? null : detail.data?.plan;

  const plan = saved ? (savedPlan?.row ?? null) : picked;
  // Düzeltilen tahsilatın kendisi plandaki ödenenin içindedir; yerine yazılacağı için geri eklenir.
  const own = saved && (savedPlan?.collections.find(({ id }) => id === saved.id) ?? saved).amount;
  const most = plan && sumAmounts([plan.remaining, own ?? 0]);

  /** Bu arada başkası tahsilat girmiş olabilir; kalan güncellenir, yazılan tutar yerinde kalır. */
  const refreshPicked = async (code) => {
    const { planId } = picked;
    if (code !== 'LEDGER_001') onReload(); // Kapalı günde useEntryWindow yeniler.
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
    },
    formOf,
    read: reader(saved?.planId ?? picked?.planId ?? null, plan, most),
    addedMessage: 'Tahsilat kaydedildi.',
    mayBeSavedWarning: 'Tahsilat kaydedilmiş olabilir. Yeniden girmeden önce planın tahsilatlarına bakın.',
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
    change('amount')(next ? nextDueText(next) : '');
    change('commissionTyped')(false); // Önceki planın tutarı için yazılan net, yeni planda komisyonu şişirirdi.
  };
  if (!saved && !picked) {
    return (
      <EntryWindow entryWindow={{ ...entryWindow, submit: undefined }} title="Hangi taksit tahsil edilecek?">
        <PlanPicker onPick={choosePlan} />
      </EntryWindow>
    );
  }

  const amount = parseAmount(form.amount);
  const all = ['Kalanın tamamı', most];
  const choices = !saved && plan.nextDueAmount < most ? [['Bu taksit', plan.nextDueAmount], all] : [all];
  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={titleOf(TITLES, entryWindow)}
      cancelTitle="Tahsilatı sil"
      cancelNote={
        current &&
        `${formatTRY(current.amount)} planın kalanına geri eklenir` +
          (current.method === 'CASH' ? ' ve kasadaki nakitten düşer.' : '.')
      }
    >
      {plan && (
        <PlanSummary plan={plan} onChangePlan={!saved && !givenPlan ? () => choosePlan(null) : undefined} />
      )}
      {!plan && detail.error && (
        <div className="gunluk-bar gunluk-muted" role="alert">
          Taksit planı okunamadı. {detail.error}
          <button type="button" className="btn btn-outline-secondary" onClick={detail.reload}>
            Yeniden dene
          </button>
        </div>
      )}
      {!plan && !detail.error && (
        <p className="gunluk-muted" role="status">
          {noPlanText(saved, detail)}
        </p>
      )}
      <AmountField entryWindow={entryWindow} />
      {plan && !locked && most > 0 && (
        <>
          <QuickAmounts choices={choices} amount={amount} onPick={change('amount')} />
          <Remaining most={most} amount={amount} />
        </>
      )}
      <ChoiceField
        label="Nasıl ödendi"
        options={Object.entries(METHODS).map(([id, name]) => ({ id, name }))}
        value={form.method}
        onChange={change('method')}
        disabled={locked}
      />
      {form.method !== 'CASH' && <BankField entryWindow={entryWindow} label="Hangi banka" />}
      {form.method === 'CARD' && <CommissionField entryWindow={entryWindow} />}
      {form.method === 'TRANSFER' && <IbanLine bankId={form.bankId} />}
      {!locked && (
        <p className="gunluk-note" aria-live="polite">
          {HINTS[form.method]} Satış toplamına eklenmez.
        </p>
      )}
      <PlaceField entryWindow={entryWindow} branchId={windowProps.branchId} />
      <DescriptionField entryWindow={entryWindow} />
      <DateField entryWindow={entryWindow} />
    </EntryWindow>
  );
}
