import React, { useEffect, useState } from 'react';
import { idText } from '../../hooks/useRegisterEntry';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { cleanIban, formatIban } from '../../utils/iban';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { commissionOf, netOf, rateOf } from '../../utils/ledgerCommission';
import { OUT_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import LedgerField from './LedgerField';

/**
 * Kartla ve havaleyle alınan paranın ortak alanları. Kesinti formda şöyle durur:
 *
 * - commission: yazılan metin; commissionMode: yazıldığı alan, 'RATE' (yüzde, varsayılan),
 *   'AMOUNT' (₺) ya da 'NET' (hesaba geçecek, ₺). Öteki iki alan bundan hesaplanır.
 * - commissionTyped: kişi kendisi yazdı. Yazmadıysa CommissionField bankanın oranıyla doldurur.
 *
 * Yeni kayıtta extraForm'a { commission: '', commissionMode: 'RATE' }, kayıtlı harekette formOf'a
 * commissionForm(entry) verilir; read içinde commissionBody ve commissionProblem kullanılır.
 */

const rateText = (rate) => rate.toLocaleString('tr-TR', { maximumFractionDigits: 2 });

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
  if (form.commissionMode === 'AMOUNT') return written;
  return form.commissionMode === 'NET'
    ? netOf({ amount, expectedCommission: written })
    : commissionOf(amount, written);
};

const UNREADABLE = {
  RATE: 'Komisyon oranını sayı olarak yazın, örneğin 1,99.',
  AMOUNT: 'Komisyonu tutar olarak yazın, örneğin 200,00.',
  NET: 'Hesaba geçecek tutarı sayı olarak yazın, örneğin 9.800,00.',
};

/** Kesinti alanındaki sorun, yoksa boş metin. */
export const commissionProblem = (form, amount) => {
  if ((form.method && form.method !== 'CARD') || !form.commission?.trim()) return '';
  if (parseAmount(form.commission) === null) return UNREADABLE[form.commissionMode] ?? UNREADABLE.RATE;
  if (!(amount > 0)) return '';
  const commission = commissionBody(form, amount);
  if (commission < 0) return 'Hesaba geçecek tutar, karttan çekilenden fazla olamaz.';
  if (commission < amount) return '';
  return form.commissionMode === 'NET'
    ? 'Hesaba geçecek tutar 0’dan büyük olmalı.'
    : 'Komisyon, tutardan küçük olmalı.';
};

const bankRateOf = ({ bankId }, banks) =>
  banks.find(({ id }) => String(id) === bankId)?.commissionRate ?? null;

/** Kişi kendisi yazmadıkça alanda durması gereken kesinti. */
const suggestion = ({ current, form }, banks) => {
  const saved = current?.method === 'CARD' && idText(current.bankId) === form.bankId;
  const rate = bankRateOf(form, banks);
  if (saved) return commissionForm(current, rate);
  return { commission: rate === null ? '' : rateText(rate), commissionMode: 'RATE' };
};

const PARTS = [
  { mode: 'AMOUNT', label: 'Kesilen komisyon (₺)', tone: OUT_TONE },
  { mode: 'RATE', label: 'Komisyon oranı (%)' },
  { mode: 'NET', label: 'Hesaba geçecek (₺)', tone: 'gunluk-cut-net' },
];

/** Komisyon, oranı ve hesaba geçecek: hangisi yazılırsa öteki ikisi hesaplanır. Banka seçilene kadar çıkmaz. */
export function CommissionField({ entryWindow }) {
  const { setup } = useLedgerSetup();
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
  const written = form.commissionMode ?? 'RATE';

  const textOf = (mode) => {
    if (mode === written) return form.commission ?? '';
    if (commission === null || problem) return '';
    if (mode === 'AMOUNT') return amountText(commission);
    return mode === 'NET'
      ? amountText(netOf({ amount, expectedCommission: commission }))
      : rateText(rateFor(amount, commission, bankRateOf(form, setup.banks)));
  };
  const write = (mode) => (text) => {
    change('commissionMode')(mode);
    change('commission')(text);
    change('commissionTyped')(true);
  };

  return (
    <div className="gunluk-cut" role="group" aria-label="Banka kesintisi">
      <p className="gunluk-cut-line">
        <span>Karttan çekilen</span> <b className="gunluk-num">{amount > 0 ? formatTRY(amount) : '—'}</b>
      </p>
      {PARTS.map(({ mode, label, tone = '' }) => (
        <LedgerField
          key={mode}
          label={label}
          inputMode="decimal"
          autoComplete="off"
          className={`gunluk-num ${tone}`.trim()}
          value={textOf(mode)}
          onChange={write(mode)}
          disabled={locked}
          problem={mode === written ? problem : ''}
          showProblem={tried}
        />
      ))}
      {commission !== null && !problem && (
        <span className="visually-hidden" role="status">
          {`Komisyon ${formatTRY(commission)}, oran %${rateText(rateFor(amount, commission, bankRateOf(form, setup.banks)))}, hesaba geçecek ${formatTRY(netOf({ amount, expectedCommission: commission }))}`}
        </span>
      )}
      <small className="gunluk-muted">
        {!locked && 'Birini yazın, ötekiler hesaplanır. '}
        {commission !== 0 && 'Komisyon, banka parayı yatırınca gider yazılır.'}
      </small>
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
