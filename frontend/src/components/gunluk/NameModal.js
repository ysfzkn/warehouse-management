import React, { useState } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerSave } from '../../hooks/useLedgerSave';
import { ledgerApi } from '../../utils/ledgerApi';
import { useAdminToast } from '../AdminToast';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

const KINDS = {
  branch: {
    label: 'Mağaza',
    editTitle: 'Mağazayı düzelt',
    save: (item) => ledgerApi.saveBranch(item),
    inactiveNote: 'Kasalarına yeni kayıt girilemez.',
  },
  bank: {
    label: 'Banka',
    editTitle: 'Bankayı düzelt',
    save: (item) => ledgerApi.saveBank(item),
    inactiveNote: 'Yeni kayıtlarda seçilemez.',
  },
  category: {
    label: 'Gider türü',
    editTitle: 'Gider türünü düzelt',
    save: (item) => ledgerApi.saveCategory(item),
    inactiveNote: 'Yeni kayıtlarda seçilemez.',
  },
};

/** Yalnızca adı olan tanımlar: kind 'branch', 'bank' ya da 'category'; item yoksa ekler. */
export default function NameModal({ kind, item, onSaved, onClose }) {
  const { label, editTitle, save: send, inactiveNote } = KINDS[kind];
  const { reload } = useLedgerSetup();
  const toast = useAdminToast();
  const { busy, error, setError, save, close } = useLedgerSave({ onClose, onReload: reload });
  const [name, setName] = useState(item?.name ?? '');
  const [tried, setTried] = useState(false);
  const [deactivating, setDeactivating] = useState(false);
  const changed = !!item && name !== item.name;

  const store = async (body, message) => {
    if (!(await save(() => send(body)))) return;
    toast.success(message);
    onSaved();
  };
  const submit = () => {
    setTried(true);
    if (!name.trim()) return;
    if (item) store({ id: item.id, name: name.trim() }, 'Değişiklik kaydedildi.');
    else store({ name: name.trim() }, `${label} eklendi.`);
  };
  const setActive = (active) =>
    store({ id: item.id, name: item.name, active }, active ? 'Yeniden etkinleştirildi.' : 'Pasife alındı.');
  const ask = (asking) => {
    setError(null);
    setDeactivating(asking);
  };

  if (deactivating) {
    return (
      <LedgerModal
        title={`${item.name} pasife alınsın mı?`}
        onClose={() => ask(false)}
        onSubmit={() => setActive(false)}
        submitLabel="Pasife al"
        busy={busy}
        error={error}
      >
        <p>
          {inactiveNote} Eski kayıtlar görünmeye devam eder. İstediğinizde yeniden etkinleştirebilirsiniz.
        </p>
      </LedgerModal>
    );
  }
  return (
    <LedgerModal
      title={item ? editTitle : `${label} ekle`}
      onClose={close}
      onSubmit={submit}
      busy={busy}
      error={error}
    >
      <LedgerField
        label={`${label} adı`}
        value={name}
        onChange={setName}
        maxLength={100}
        autoComplete="off"
        problem={name.trim() ? '' : 'Bir ad yazın.'}
        showProblem={tried}
      />
      {item && (
        <div className="gunluk-bar">
          <button
            type="button"
            className="btn btn-outline-secondary"
            disabled={changed}
            onClick={() => (item.active ? ask(true) : setActive(true))}
          >
            {item.active ? 'Pasife al' : 'Yeniden etkinleştir'}
          </button>
          {changed && <span className="gunluk-muted">Önce yazdığınız değişikliği kaydedin.</span>}
        </div>
      )}
    </LedgerModal>
  );
}
