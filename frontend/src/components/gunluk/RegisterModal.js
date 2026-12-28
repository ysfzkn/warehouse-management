import React, { useState } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerSave } from '../../hooks/useLedgerSave';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { useAdminToast } from '../AdminToast';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

const formOf = ({ name, openingCash, openingDate }) => ({ name, cash: amountText(openingCash), openingDate });

/** Kasa ekler; register verilirse onu düzeltir. Neyin değişebileceğini openingEditable söyler. */
export default function RegisterModal({ branch, register, onSaved, onClose }) {
  const { me, reload } = useLedgerSetup();
  const toast = useAdminToast();
  const { busy, error, setError, save, close } = useLedgerSave({ onClose, onReload: reload });
  // Açıldığı andaki hâli: arkada yenilenen liste sürümü değiştirip çakışmayı gizlememeli.
  const [current, setCurrent] = useState(register);
  const [form, setForm] = useState(() =>
    register ? formOf(register) : { name: '', cash: '', openingDate: me.today }
  );
  const [tried, setTried] = useState(false);
  const [deactivating, setDeactivating] = useState(false);
  const change = (field) => (value) => setForm((old) => ({ ...old, [field]: value }));

  const openingLocked = !!current && !current.openingEditable;
  const openingCash = !current && !form.cash.trim() ? 0 : parseAmount(form.cash);
  const problems = {
    name: form.name.trim() ? '' : 'Bir ad yazın.',
    cash: openingCash === null ? 'Açılış nakdini sayı olarak yazın, örneğin 1.250,50.' : '',
    openingDate:
      form.openingDate && form.openingDate <= me.today ? '' : 'Bugünü ya da geçmiş bir günü seçin.',
  };

  const loadFresh = async (message) => {
    const fresh = await reload();
    const latest = fresh?.setup.branches
      .flatMap(({ registers }) => registers)
      .find(({ id }) => id === current?.id);
    if (!latest) return;
    setCurrent(latest);
    setForm(formOf(latest));
    setDeactivating(false);
    setError(`${message} Güncel hâli yüklendi, kontrol edip yeniden kaydedin.`);
  };
  const store = async (body, message) => {
    if (!(await save(() => ledgerApi.saveRegister(body), { onStale: loadFresh }))) return;
    toast.success(message);
    onSaved();
  };
  const submit = () => {
    setTried(true);
    if (problems.name || problems.cash || problems.openingDate) return;
    const values = { name: form.name.trim(), openingCash, openingDate: form.openingDate };
    if (current) store({ id: current.id, ...values, version: current.version }, 'Değişiklik kaydedildi.');
    else store({ branchId: branch.id, ...values }, 'Kasa eklendi.');
  };
  const setActive = (active) => {
    const { id, name, openingCash: cash, openingDate, version } = current;
    store(
      { id, name, openingCash: cash, openingDate, active, version },
      active ? 'Yeniden etkinleştirildi.' : 'Pasife alındı.'
    );
  };
  const ask = (asking) => {
    setError(null);
    setDeactivating(asking);
  };

  if (deactivating) {
    return (
      <LedgerModal
        title={`${current.name} pasife alınsın mı?`}
        onClose={() => ask(false)}
        onSubmit={() => setActive(false)}
        submitLabel="Pasife al"
        busy={busy}
        error={error}
      >
        <p>
          Bu kasaya yeni kayıt girilemez. Eski kayıtlar görünmeye devam eder. İstediğinizde yeniden
          etkinleştirebilirsiniz.
        </p>
      </LedgerModal>
    );
  }
  return (
    <LedgerModal
      title={current ? 'Kasayı düzelt' : `${branch.name}, kasa ekle`}
      onClose={close}
      onSubmit={submit}
      busy={busy}
      error={error}
    >
      <LedgerField
        label="Kasa adı"
        value={form.name}
        onChange={change('name')}
        maxLength={100}
        autoComplete="off"
        problem={problems.name}
        showProblem={tried}
      />
      <LedgerField
        label="Açılış nakdi (₺)"
        value={form.cash}
        onChange={change('cash')}
        inputMode="decimal"
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-num"
        disabled={openingLocked}
        hint={current ? undefined : 'Açılış günü kasada bulunan nakit. Kasa boşsa boş bırakın.'}
        problem={problems.cash}
        showProblem={tried}
      />
      <LedgerField
        label="Açılış tarihi"
        type="date"
        max={me.today}
        value={form.openingDate}
        onChange={change('openingDate')}
        disabled={openingLocked}
        hint="Bu tarihten önceye kayıt girilemez."
        problem={problems.openingDate}
        showProblem={tried}
      />
      {openingLocked && (
        <p className="gunluk-note">
          Bu kasada gün kapatıldığı için açılış nakdi ve tarihi artık değişmez. Farkı “Para koy” ya da “Para
          al” ile düzeltin.
        </p>
      )}
      {current && (
        <div>
          <button
            type="button"
            className="btn btn-outline-secondary"
            onClick={() => (current.active ? ask(true) : setActive(true))}
          >
            {current.active ? 'Pasife al' : 'Yeniden etkinleştir'}
          </button>
        </div>
      )}
    </LedgerModal>
  );
}
