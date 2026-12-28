import React, { useState } from 'react';
import { freshlyLoaded, useLedgerSave } from '../../hooks/useLedgerSave';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useRequestId } from '../../hooks/useRequestId';
import { formatIsoDateTr } from '../../utils/date';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { itemName } from '../../utils/ledgerItems';
import { formatTRY } from '../../utils/money';
import { useAdminToast } from '../AdminToast';
import EntryHistory, { formatLedgerTime } from './EntryHistory';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

const TYPE = 'OPENING_RECEIVABLE';
const MAY_BE_SAVED =
  'Kaydın yapılıp yapılmadığı öğrenilemedi. Yapılmış olabilir; bu pencerede yeniden “Kaydet”e basmanız ' +
  'güvenlidir, ikinci kayıt oluşmaz.';

const formOf = ({ amount, date, bankId, description }) => ({
  amount: amountText(amount),
  date,
  bankId: String(bankId),
  description: description ?? '',
});

const sameValues = (entry, body) =>
  ['amount', 'date', 'bankId'].every((field) => entry[field] === body[field]) &&
  (entry.description ?? null) === body.description;

/**
 * Devreden banka alacağı (yalnızca yönetici): entry yoksa bankId seçili yeni alacak, varsa o kaydın
 * düzeltmesi, iptali ve geçmişi. onSaved kayıttan ya da iptalden sonra, onReload ise sayfadaki
 * veri eskimiş olabileceğinde çağrılır.
 */
export default function ReceivableModal({ entry, bankId, onSaved, onClose, onReload }) {
  const { me, setup } = useLedgerSetup();
  const toast = useAdminToast();
  const requestId = useRequestId();
  const { busy, error, setError, save, close, mayBeSaved } = useLedgerSave({ onClose, onReload });
  const [current, setCurrent] = useState(entry);
  const [form, setForm] = useState(() =>
    entry ? formOf(entry) : { amount: '', date: me.today, bankId: String(bankId), description: '' }
  );
  const [tried, setTried] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [reason, setReason] = useState('');
  const change = (field) => (value) => setForm((old) => ({ ...old, [field]: value }));

  const amount = parseAmount(form.amount);
  const problems = {
    amount: amount > 0 ? '' : 'Tutarı 0’dan büyük bir sayı olarak yazın, örneğin 1.250,50.',
    date: form.date && form.date <= me.today ? '' : 'Bugünü ya da geçmiş bir günü seçin.',
  };
  const locked = !!current && !current.editable;
  const banks = setup.banks.filter(
    ({ id, active }) => active || id === current?.bankId || String(id) === form.bankId
  );

  const show = (fresh) => {
    setCurrent(fresh);
    setForm(formOf(fresh));
    ask(false);
  };
  const ask = (asking) => {
    setError(null);
    setTried(false);
    setCancelling(asking);
  };

  /** Tek kaydı okuyan uç yok; devreden alacak az olduğu için hepsi okunup içinden bulunur. */
  const loadFresh = async (advice) => {
    const [page] = await Promise.all([
      ledgerApi.entries({ type: TYPE, size: 200 }).catch(() => null),
      onReload(),
    ]);
    if (!page) return; // Sunucunun söylediği ve yazılanlar pencerede kalır.
    const fresh = page.content.find(({ id }) => id === current?.id);
    if (!fresh) {
      toast.warning('Bu kayıt siz açtıktan sonra değişti ve artık listede yok.');
      onClose();
      return;
    }
    show(fresh);
    setError(freshlyLoaded(fresh.editable ? advice : '.'));
  };

  const finish = (message) => {
    toast.success(message);
    onSaved();
  };

  /** Sunucu aynı requestId için ilk kaydı döndürdü; ekrandaki değerler henüz deftere geçmedi. */
  const continueFromFirstAttempt = (saved) => {
    if (saved.editable) setCurrent(saved);
    else show(saved);
    setError(
      `İlk denemeniz ${formatIsoDateTr(saved.date)} tarihiyle ${formatTRY(saved.amount)} olarak kaydedilmiş. ` +
        (saved.editable ? 'Ekrandaki değerlerle düzeltmek için yeniden kaydedin.' : 'Artık düzeltilemez.')
    );
  };

  const submit = async () => {
    setTried(true);
    if (problems.amount || problems.date) return;
    const body = {
      type: TYPE,
      amount,
      date: form.date,
      bankId: Number(form.bankId),
      description: form.description.trim() || null,
    };
    if (current) {
      const { id, version } = current;
      if (
        await save(() => ledgerApi.updateEntry(id, { ...body, version }), {
          onStale: () => loadFresh(', kontrol edip yeniden kaydedin.'),
        })
      ) {
        finish('Kayıt düzeltildi.');
      }
      return;
    }
    const saved = await save(() => ledgerApi.createEntry({ requestId, ...body }), {
      unansweredMessage: MAY_BE_SAVED,
    });
    if (!saved) return;
    if (mayBeSaved() && !sameValues(saved, body)) continueFromFirstAttempt(saved);
    else finish('Devreden alacak eklendi.');
  };

  /** Yeniden açılan pencere yeni requestId alır; uyarılmayan kişi aynı alacağı ikinci kez girebilir. */
  const closeWindow = () => {
    if (!current && mayBeSaved()) {
      toast.warning(
        'Devreden alacak kaydedilmiş olabilir. Yeniden girmeden önce Banka takibi ekranında bankanın ' +
          'bekleyen listesine bakın.'
      );
    }
    close();
  };

  const cancelEntry = async () => {
    setTried(true);
    if (!reason.trim()) return;
    const { id, version } = current;
    if (
      await save(() => ledgerApi.cancelEntry(id, { reason: reason.trim(), version }), {
        onStale: () => loadFresh('. Hâlâ gerekiyorsa yeniden iptal edin.'),
      })
    ) {
      finish('Kayıt iptal edildi.');
    }
  };

  if (cancelling) {
    return (
      <LedgerModal
        title="Devreden alacağı iptal et"
        onClose={() => ask(false)}
        onSubmit={cancelEntry}
        submitLabel="İptal et"
        busy={busy}
        error={error}
      >
        <p>
          {formatTRY(current.amount)} bankanın bekleyen toplamından düşer. Kayıt silinmez, iptal edildiği
          geçmişte görünür.
        </p>
        <LedgerField
          key="reason"
          label="İptal sebebi"
          value={reason}
          onChange={setReason}
          maxLength={300}
          autoComplete="off"
          problem={reason.trim() ? '' : 'Kaydı neden iptal ettiğinizi yazın.'}
          showProblem={tried}
        />
      </LedgerModal>
    );
  }
  return (
    <LedgerModal
      title={current ? 'Devreden alacağı düzelt' : 'Devreden alacak ekle'}
      onClose={closeWindow}
      onSubmit={locked ? undefined : submit}
      busy={busy}
      error={error}
    >
      {locked && <p className="gunluk-note">{current.lockReason}</p>}
      <LedgerField
        key="amount"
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
      {current && (
        <>
          <div className="gunluk-bar">
            <span className="gunluk-muted gunluk-grow">
              {current.createdBy} girdi, {formatLedgerTime(current.createdAt)}
            </span>
            {!locked && (
              <button type="button" className="btn btn-outline-secondary" onClick={() => ask(true)}>
                Kaydı iptal et
              </button>
            )}
          </div>
          <EntryHistory key={`${current.id} ${current.version}`} entryId={current.id} />
        </>
      )}
    </LedgerModal>
  );
}
