import React, { useState } from 'react';
import { useLedgerSave } from '../../hooks/useLedgerSave';
import { ledgerApi } from '../../utils/ledgerApi';
import { useAdminToast } from '../AdminToast';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

/** Kasanın en son kapanışını sebep yazarak geri açma. register.closing dolu olmalıdır. */
export default function ReopenDayModal({ register, onSaved, onClose, onReload }) {
  const toast = useAdminToast();
  const { busy, error, save, close } = useLedgerSave({ onClose, onReload });
  const [reason, setReason] = useState('');
  const [tried, setTried] = useState(false);

  const submit = async () => {
    setTried(true);
    if (!reason.trim()) return;
    const reopened = await save(() => ledgerApi.reopenDay(register.closing.id, { reason: reason.trim() }));
    if (reopened) {
      toast.success('Gün yeniden açıldı.');
      onSaved();
    } else {
      onReload(); // Başkası açmış olabilir; arkadaki kasa satırı güncel olsun.
    }
  };

  return (
    <LedgerModal
      title={`${register.branchName}, ${register.registerName}, günü aç`}
      onClose={close}
      onSubmit={submit}
      submitLabel="Günü aç"
      busy={busy}
      error={error}
    >
      <p>
        Kapanışla yazılan kasa farkı kalkar ve bu kapanışın kilitlediği günlere yeniden kayıt girilebilir.
      </p>
      <LedgerField
        label="Açma sebebi"
        value={reason}
        onChange={setReason}
        maxLength={300}
        autoComplete="off"
        problem={reason.trim() ? '' : 'Günü neden açtığınızı yazın.'}
        showProblem={tried}
      />
    </LedgerModal>
  );
}
