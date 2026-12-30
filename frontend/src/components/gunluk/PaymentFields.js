import React, { useEffect, useId, useState } from 'react';
import { idText } from '../../hooks/useRegisterEntry';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { cleanIban, formatIban } from '../../utils/iban';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { commissionOf, netOf, rateOf } from '../../utils/ledgerCommission';
import { OUT_TONE, outgoingTRY } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import LedgerField from './LedgerField';

/**
 * Kartla ve havaleyle alınan paranın ortak alanları. Kesinti formda şöyle durur:
 *
 * - commission: yazılan metin; commissionMode: 'RATE' (yüzde, varsayılan) ya da 'AMOUNT' (₺)
 * - commissionTyped: kişi kendisi yazdı. Yazmadıysa CommissionField bankanın oranıyla doldurur.
 *
 * Yeni kayıtta extraForm'a { commission: '', commissionMode: 'RATE' }, kayıtlı harekette formOf'a
 * commissionForm(entry) verilir; read içinde commissionBody ve commissionProblem kullanılır.
 */

const rateText = (rate) => rate.toLocaleString('tr-TR', { maximumFractionDigits: 2 });
const isAmount = ({ commissionMode }) => commissionMode === 'AMOUNT';

/** Kesintinin oranı. Küçük tutarda kuruşa yuvarlanan kesintiden geri hesaplanan oran bankanınkinden
 * sapar (50 ₺'de %1,79 → 0,90 → %1,8); kesinti bankanın oranına da uyuyorsa o alınır. */
const rateFor = (amount, commission, bankRate) =>
  bankRate !== null && commissionOf(amount, bankRate) === commission ? bankRate : rateOf(amount, commission);

/** Kayıtlı kesinti: tam bir orana denk geliyorsa oranla açılır ki tutar düzeltilince o da uysun.
 * bankRate bilinmiyorsa verilmez; pencere açılınca CommissionField bankanınkiyle düzeltir. */
export const commissionForm = ({ amount, expectedCommission }, bankRate = null) => {
  if (expectedCommission === null || expectedCommission === undefined) {
    return { commission: '', commissionMode: 'RATE' };
  }
  const rate = rateFor(amount, expectedCommission, bankRate);
  return commissionOf(amount, rate) === expectedCommission
    ? { commission: rateText(rate), commissionMode: 'RATE' }
    : { commission: amountText(expectedCommission), commissionMode: 'AMOUNT' };
};

/** İsteğin expectedCommission'ı; kesinti yazılmadıysa ya da para kartla değilse null. */
export const commissionBody = (form, amount) => {
  if (form.method && form.method !== 'CARD') return null;
  const written = parseAmount(form.commission);
  if (written === null || !(amount > 0)) return null;
  return isAmount(form) ? written : commissionOf(amount, written);
};

/** Kesinti alanındaki sorun, yoksa boş metin. */
export const commissionProblem = (form, amount) => {
  if ((form.method && form.method !== 'CARD') || !form.commission?.trim()) return '';
  if (parseAmount(form.commission) === null) {
    return isAmount(form)
      ? 'Kesintiyi tutar olarak yazın, örneğin 200,00.'
      : 'Kesinti oranını sayı olarak yazın, örneğin 1,99.';
  }
  return amount > 0 && commissionBody(form, amount) >= amount ? 'Kesinti, tutardan küçük olmalı.' : '';
};

const bankRateOf = ({ bankId }, banks) =>
  banks.find(({ id }) => String(id) === bankId)?.commissionRate ?? null;

/** Kişi kendisi yazmadıkça alanda durması gereken kesinti. */
const suggestion = ({ current, form }, banks) => {
  const saved = current?.method === 'CARD' && idText(current.bankId) === form.bankId;
  const rate = bankRateOf(form, banks);
  if (saved) return commissionForm(current, rate);
  const commissionMode = isAmount(form) ? 'AMOUNT' : 'RATE';
  if (rate === null) return { commission: '', commissionMode };
  if (commissionMode === 'RATE') return { commission: rateText(rate), commissionMode };
  const amount = parseAmount(form.amount);
  return { commission: amount > 0 ? amountText(commissionOf(amount, rate)) : '', commissionMode };
};

const UNITS = [
  { mode: 'RATE', sign: '%', name: 'Kesintiyi oranla yaz' },
  { mode: 'AMOUNT', sign: '₺', name: 'Kesintiyi tutarla yaz' },
];

/** Karttan çekilen, kesilen komisyon ve hesaba geçecek tutar. commission yazılmadıysa null: net bilinmez. */
function CardBreakdown({ amount, commission }) {
  const known = commission !== null;
  return (
    <div className="gunluk-net" aria-live="polite">
      <p>
        <span>Karttan çekilen</span> <b className="gunluk-num">{formatTRY(amount)}</b>
      </p>
      <p>
        <span>Kesilen komisyon</span>{' '}
        {known ? (
          <b className={`gunluk-num ${OUT_TONE}`}>{outgoingTRY(commission)}</b>
        ) : (
          <span className="gunluk-muted">Yazılmadı</span>
        )}
      </p>
      {known && (
        <p className="gunluk-net-total">
          <span>Hesaba geçecek</span>{' '}
          <strong className="gunluk-num">
            {formatTRY(netOf({ amount, expectedCommission: commission }))}
          </strong>
        </p>
      )}
      {commission !== 0 && (
        <small className="gunluk-muted">
          {known
            ? 'Komisyon, banka parayı yatırınca gider yazılır.'
            : 'Komisyonu yazarsanız hesaba geçecek tutar görünür.'}
        </small>
      )}
    </div>
  );
}

/** Bankanın karttan keseceği ve hesaba geçecek tutar; banka seçilene kadar çıkmaz. */
export function CommissionField({ entryWindow }) {
  const { setup } = useLedgerSetup();
  const unitName = useId();
  const { form, change, problems, tried, locked } = entryWindow;
  const wanted = suggestion(entryWindow, setup.banks);
  const follows = !locked && !!form.bankId && !form.commissionTyped;
  const outdated =
    follows && (form.commission !== wanted.commission || form.commissionMode !== wanted.commissionMode);
  useEffect(() => {
    if (!outdated) return;
    change('commission')(wanted.commission);
    change('commissionMode')(wanted.commissionMode);
  }, [outdated, change, wanted.commission, wanted.commissionMode]);

  if (!form.bankId || (locked && !form.commission)) return null;
  const amount = parseAmount(form.amount);
  const commission = commissionBody(form, amount);
  const problem = problems.commission ?? commissionProblem(form, amount);

  const pickUnit = (mode) => {
    // Aynı kesinti öteki birimle yazılır; "2" yüzdeyken iki liraya dönüşmesin.
    let text = '';
    if (commission !== null) {
      text =
        mode === 'AMOUNT'
          ? amountText(commission)
          : rateText(rateFor(amount, commission, bankRateOf(form, setup.banks)));
    }
    change('commissionMode')(mode);
    change('commission')(text);
    if (entryWindow.current) change('commissionTyped')(true);
  };

  return (
    <div className="gunluk-commission">
      <LedgerField
        label={isAmount(form) ? 'Banka kesintisi (₺)' : 'Banka kesintisi (%)'}
        inputMode="decimal"
        placeholder="Yok"
        autoComplete="off"
        className="gunluk-num"
        value={form.commission ?? ''}
        onChange={(text) => {
          change('commission')(text);
          change('commissionTyped')(true);
        }}
        disabled={locked}
        problem={problem}
        showProblem={tried}
      />
      <div className="gunluk-choices gunluk-unit" role="radiogroup" aria-label="Kesinti nasıl yazılsın">
        {UNITS.map(({ mode, sign, name }) => (
          <label key={mode}>
            <input
              type="radio"
              name={unitName}
              aria-label={name}
              checked={isAmount(form) === (mode === 'AMOUNT')}
              onChange={() => pickUnit(mode)}
              disabled={locked}
            />
            <span aria-hidden="true">{sign}</span>
          </label>
        ))}
      </div>
      {amount > 0 && !problem && <CardBreakdown amount={amount} commission={commission} />}
    </div>
  );
}

/** Bankanın müşteriye verilecek IBAN'ı ve kopyalama düğmesi; IBAN girilmemişse çizilmez. */
export function IbanLine({ bankId }) {
  const { setup } = useLedgerSetup();
  const [result, setResult] = useState(null);
  const { name, iban } = setup.banks.find(({ id }) => String(id) === idText(bankId)) ?? {};
  if (!iban) return null;

  const copy = async () => {
    let done = true;
    try {
      await navigator.clipboard.writeText(cleanIban(iban));
    } catch {
      done = false; // Güvenli olmayan bağlantıda ya da izin verilmeyince pano kapalıdır.
    }
    setResult({ iban, text: done ? 'Kopyalandı.' : 'Kopyalanamadı, IBAN’ı elle seçip kopyalayın.' });
  };
  return (
    <div className="gunluk-iban">
      <span className="gunluk-grow">
        <span className="gunluk-muted">IBAN</span>{' '}
        <span className="gunluk-iban-number">{formatIban(iban)}</span>
      </span>
      <button
        type="button"
        className="btn btn-outline-secondary gunluk-row-btn"
        aria-label={`Kopyala, ${name} IBAN’ı`}
        onClick={copy}
      >
        <i className="fas fa-copy me-2" aria-hidden="true" />
        Kopyala
      </button>
      <p className="gunluk-muted gunluk-line" role="status">
        {result?.iban === iban && result.text}
      </p>
    </div>
  );
}
