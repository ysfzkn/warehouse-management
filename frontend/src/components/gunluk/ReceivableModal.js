import React from 'react';
import { useEntryWindow } from '../../hooks/useEntryWindow';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { itemName } from '../../utils/ledgerItems';
import { formatTRY } from '../../utils/money';
import EntryWindow from './EntryWindow';
import LedgerField from './LedgerField';

const TYPE = 'OPENING_RECEIVABLE';

const formOf = ({ amount, date, bankId, description }) => ({
  amount: amountText(amount),
  date,
  bankId: String(bankId),
  description: description ?? '',
});

const reader = (today) => (form) => {
  const amount = parseAmount(form.amount);
  return {
    body: {
      type: TYPE,
      amount,
      date: form.date,
      bankId: Number(form.bankId),
      description: form.description.trim() || null,
    },
    problems: {
      amount: amount > 0 ? '' : 'Tutarı 0’dan büyük bir sayı olarak yazın, örneğin 1.250,50.',
      date: form.date && form.date <= today ? '' : 'Bugünü ya da geçmiş bir günü seçin.',
    },
  };
};

/** Tek kaydı okuyan uç yok; devreden alacak az olduğu için hepsi okunup içinden bulunur. */
const loadEntry = async (entryId) => {
  const { content } = await ledgerApi.entries({ type: TYPE, size: 200 });
  return content.find(({ id }) => id === entryId) ?? null;
};

/**
 * Devreden banka alacağı (yalnızca yönetici): entry yoksa bankId seçili yeni alacak, varsa o kaydın
 * düzeltmesi, iptali ve geçmişi. onSaved kayıttan ya da iptalden sonra, onReload ise sayfadaki
 * veri eskimiş olabileceğinde çağrılır.
 */
export default function ReceivableModal({ entry, bankId, onSaved, onClose, onReload }) {
  const { me, setup } = useLedgerSetup();
  const entryWindow = useEntryWindow({
    entry,
    initialForm: { amount: '', date: me.today, bankId: String(bankId), description: '' },
    formOf,
    read: reader(me.today),
    loadEntry,
    addedMessage: 'Devreden alacak eklendi.',
    mayBeSavedWarning:
      'Devreden alacak kaydedilmiş olabilir. Yeniden girmeden önce Banka takibi ekranında bankanın ' +
      'bekleyen listesine bakın.',
    onSaved,
    onClose,
    onReload,
  });
  const { current, form, change, problems, tried, locked } = entryWindow;
  const banks = setup.banks.filter(
    ({ id, active }) => active || id === current?.bankId || String(id) === form.bankId
  );

  return (
    <EntryWindow
      entryWindow={entryWindow}
      title={current ? 'Devreden alacağı düzelt' : 'Devreden alacak ekle'}
      cancelTitle="Devreden alacağı iptal et"
      cancelNote={current && `${formatTRY(current.amount)} bankanın bekleyen toplamından düşer.`}
    >
      <LedgerField
        label="Tutar (₺)"
        value={form.amount}
        onChange={change('amount')}
        inputMode="decimal"
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-big gunluk-num"
        disabled={locked}
        problem={problems.amount}
        showProblem={tried}
      />
      <LedgerField
        label="Banka"
        as="select"
        value={form.bankId}
        onChange={change('bankId')}
        disabled={locked}
      >
        {banks.map((bank) => (
          <option key={bank.id} value={bank.id}>
            {itemName(bank)}
          </option>
        ))}
      </LedgerField>
      <LedgerField
        label="Tarih"
        type="date"
        max={me.today}
        value={form.date}
        onChange={change('date')}
        disabled={locked}
        hint="Satışların yapıldığı gün. Bankanın ödemesi bu günden önceye işlenemez."
        problem={problems.date}
        showProblem={tried}
      />
      <LedgerField
        label="Açıklama (isteğe bağlı)"
        value={form.description}
        onChange={change('description')}
        maxLength={300}
        autoComplete="off"
        disabled={locked}
      />
      {!current && (
        <p className="gunluk-note">
          Günlük’ten önce yapılmış, parası henüz yatmamış kart satışları içindir. Satış toplamına eklenmez.
        </p>
      )}
    </EntryWindow>
  );
}
