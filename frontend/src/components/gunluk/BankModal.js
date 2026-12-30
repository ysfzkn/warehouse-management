import React, { useLayoutEffect, useState } from 'react';
import { useLedgerSave } from '../../hooks/useLedgerSave';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { cleanIban, formatIban, isIban } from '../../utils/iban';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { useAdminToast } from '../AdminToast';
import DefinitionWindow from './DefinitionWindow';
import LedgerField from './LedgerField';

const MAX_RATE = 50;
const EMPTY = { name: '', iban: '', rate: '', balance: '', openingDate: '' };

const hasValue = (value) => value !== null && value !== undefined;

const formOf = ({ name, iban, commissionRate, openingBalance, openingDate }) => ({
  name,
  iban: formatIban(iban),
  rate: hasValue(commissionRate) ? commissionRate.toLocaleString('tr-TR', { maximumFractionDigits: 2 }) : '',
  balance: hasValue(openingBalance) ? amountText(openingBalance) : '',
  openingDate: openingDate ?? '',
});

/** Başlangıç bakiyesi eksi olabilir: "-1.250,50" → -1250.5; okunamazsa null. */
const parseBalance = (text) => {
  const [, minus, digits] = /^\s*([-−]?)\s*(.*)$/.exec(text);
  const amount = parseAmount(digits);
  return minus && amount ? -amount : amount;
};

const ibanProblem = (text) => {
  const iban = cleanIban(text);
  if (!iban || isIban(iban)) return '';
  if (!iban.startsWith('TR')) return 'IBAN’ı başındaki TR ile birlikte yazın.';
  if (iban.length !== 26) return `IBAN, TR ile birlikte 26 karakterdir; ${iban.length} karakter yazdınız.`;
  return 'Bu IBAN geçerli değil, bir hanesi yanlış olabilir. Bankanızdaki IBAN ile karşılaştırın.';
};

const read = (form, today) => {
  const rate = form.rate.trim() ? parseAmount(form.rate) : null;
  const balance = form.balance.trim() ? parseBalance(form.balance) : null;
  const rateBad = !!form.rate.trim() && (rate === null || rate > MAX_RATE);
  const dateProblem = () => {
    if (!form.openingDate) return form.balance.trim() ? 'Bakiyenin hangi güne ait olduğunu seçin.' : '';
    return form.openingDate > today ? 'Bugünü ya da geçmiş bir günü seçin.' : '';
  };
  const balanceProblem = () => {
    if (form.balance.trim()) return balance === null ? 'Bakiyeyi sayı olarak yazın, örneğin 1.250,50.' : '';
    return form.openingDate ? 'Bakiyeyi yazın ya da tarihini silin.' : '';
  };
  return {
    values: {
      name: form.name.trim(),
      iban: cleanIban(form.iban) || null,
      commissionRate: rate,
      openingBalance: balance,
      openingDate: form.openingDate || null,
    },
    problems: {
      name: form.name.trim() ? '' : 'Bir ad yazın.',
      iban: ibanProblem(form.iban),
      rate: rateBad ? `Oranı 0 ile ${MAX_RATE} arasında yazın, örneğin 1,99.` : '',
      balance: balanceProblem(),
      openingDate: dateProblem(),
    },
  };
};

/** Yazılırken dörtlü gruplanan IBAN. Ortadan düzeltirken imleç yerinde kalsın diye konumu saklanır. */
function IbanField({ value, onChange, ...rest }) {
  const [caret, setCaret] = useState(null);
  useLayoutEffect(() => {
    if (caret && document.activeElement === caret.input) caret.input.setSelectionRange(caret.at, caret.at);
  }, [caret]);
  const type = (text) => {
    const input = document.activeElement;
    // Grup boşluğu sonradan eklendiği için imleç, solundaki karakterlerin yeni yerine göre bulunur.
    if (input?.value === text) {
      setCaret({ input, at: formatIban(text.slice(0, input.selectionStart)).length });
    }
    onChange(formatIban(text));
  };
  return (
    <LedgerField
      {...rest}
      label="IBAN (isteğe bağlı)"
      value={value}
      onChange={type}
      maxLength={42}
      autoComplete="off"
      autoCapitalize="characters"
      spellCheck={false}
      placeholder="TR00 0000 0000 0000 0000 0000 00"
      className="gunluk-num"
    />
  );
}

/**
 * Banka ekler; item verilirse onu düzeltir. PUT bütün alanları yazdığı için etkinlik değişirken de
 * hepsi gönderilir, yoksa IBAN, oran ve bakiye silinirdi.
 */
export default function BankModal({ item, onSaved, onClose }) {
  const { me, reload } = useLedgerSetup();
  const toast = useAdminToast();
  const { busy, error, setError, save, close } = useLedgerSave({ onClose, onReload: reload });
  const [form, setForm] = useState(() => (item ? formOf(item) : EMPTY));
  const [tried, setTried] = useState(false);
  const [deactivating, setDeactivating] = useState(false);
  const change = (field) => (value) => setForm((old) => ({ ...old, [field]: value }));

  const { values, problems } = read(form, me.today);
  const stored = item && formOf(item);
  const changed = !!stored && Object.keys(stored).some((field) => stored[field] !== form[field]);

  const store = async (body, message) => {
    if (!(await save(() => ledgerApi.saveBank(body)))) return;
    toast.success(message);
    onSaved();
  };
  const submit = () => {
    setTried(true);
    if (Object.values(problems).some(Boolean)) return;
    if (item) store({ id: item.id, ...values }, 'Değişiklik kaydedildi.');
    else store(values, 'Banka eklendi.');
  };
  const setActive = (active) => {
    const { id, name, iban, commissionRate, openingBalance, openingDate } = item;
    store(
      {
        id,
        name,
        active,
        iban: iban ?? null,
        commissionRate: commissionRate ?? null,
        openingBalance: openingBalance ?? null,
        openingDate: openingDate ?? null,
      },
      active ? 'Yeniden etkinleştirildi.' : 'Pasife alındı.'
    );
  };
  const ask = (asking) => {
    setError(null);
    setDeactivating(asking);
  };

  return (
    <DefinitionWindow
      item={item}
      title={item ? 'Bankayı düzelt' : 'Banka ekle'}
      inactiveNote="Yeni kayıtlarda seçilemez."
      changed={changed}
      deactivating={deactivating}
      onAskDeactivate={ask}
      onSetActive={setActive}
      onClose={close}
      onSubmit={submit}
      busy={busy}
      error={error}
    >
      <LedgerField
        label="Banka adı"
        value={form.name}
        onChange={change('name')}
        maxLength={100}
        autoComplete="off"
        problem={problems.name}
        showProblem={tried}
      />
      <IbanField value={form.iban} onChange={change('iban')} problem={problems.iban} showProblem={tried} />
      <LedgerField
        label="Kart kesintisi oranı (%, isteğe bağlı)"
        value={form.rate}
        onChange={change('rate')}
        inputMode="decimal"
        placeholder="1,99"
        autoComplete="off"
        className="gunluk-num"
        hint="Kartla satışta kesinti bu oranla hesaplanır, o sırada değiştirilebilir."
        problem={problems.rate}
        showProblem={tried}
      />
      {/* Telefonun sayı klavyesinde eksi işareti yoktur; bu alan olağan klavyeyle açılır. */}
      <LedgerField
        label="Başlangıç bakiyesi (₺, isteğe bağlı)"
        value={form.balance}
        onChange={change('balance')}
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-num"
        hint="Hesap eksideyse başına eksi koyun, örneğin -1.250,50. Yalnızca yönetici görür."
        problem={problems.balance}
        showProblem={tried}
      />
      <LedgerField
        label="Bakiyenin tarihi"
        type="date"
        max={me.today}
        value={form.openingDate}
        onChange={change('openingDate')}
        hint="O günün başındaki bakiyeyi yazın; o günkü ve sonraki hareketler üstüne eklenir."
        problem={problems.openingDate}
        showProblem={tried}
      />
    </DefinitionWindow>
  );
}
