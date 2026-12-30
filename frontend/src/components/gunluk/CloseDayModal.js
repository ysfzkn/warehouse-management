import React, { useState } from 'react';
import { useLedgerSave } from '../../hooks/useLedgerSave';
import { formatDayTr } from '../../utils/date';
import { cashDifference, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { formatTRY } from '../../utils/money';
import { useAdminToast } from '../AdminToast';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

const NOT_COUNTED = 'Saydığınız tutarı yazın.';

const resultOf = (expected, counted) => {
  if (counted === null) return NOT_COUNTED;
  const difference = cashDifference(expected, counted);
  if (difference === 0) return 'Kasa tam.';
  return `Kasada ${formatTRY(Math.abs(difference))} ${difference < 0 ? 'eksik' : 'fazla'}.`;
};

/**
 * Kasayı sayıp günü kapatma. register: gün görünümünün kasa satırı (RegisterDayDto). İstek,
 * kişinin gördüğü "olması gereken" tutarla gider; tutar bu arada değiştiyse yenisi gösterilir ve
 * yeniden onay beklenir.
 */
export default function CloseDayModal({ register, date, onSaved, onClose, onReload }) {
  const toast = useAdminToast();
  const { busy, error, setError, save, close } = useLedgerSave({ onClose, onReload });
  const [expected, setExpected] = useState(register.balance);
  const [text, setText] = useState('');
  const [tried, setTried] = useState(false);
  const counted = parseAmount(text);

  const loadExpected = async () => {
    let fresh;
    try {
      const { registers } = await ledgerApi.day({ date });
      fresh = registers.find(({ registerId }) => registerId === register.registerId);
    } catch {
      return; // Sunucunun söylediği ve sayılan tutar pencerede kalır.
    }
    if (!fresh?.closable) {
      toast.warning('Bu gün artık kapatılamıyor. Kasanın güncel durumuna bakın.');
      onClose();
      return;
    }
    setExpected(fresh.balance);
    setError(
      'Kasadaki nakit siz sayarken değişti. Olması gereken tutar yenilendi, farkı kontrol edip yeniden kapatın.'
    );
  };

  const submit = async () => {
    setTried(true);
    if (counted === null) return;
    const closing = await save(
      () => ledgerApi.closeDay({ registerId: register.registerId, date, counted, expected }),
      {
        onStale: loadExpected,
        unansweredMessage:
          'Sunucudan yanıt gelmedi, kasa kapatılmış olabilir. Pencereyi kapatıp kasanın durumuna bakın.',
      }
    );
    if (closing) {
      toast.success('Kasa kapatıldı.');
      onSaved();
    } else {
      onReload();
    }
  };

  return (
    <LedgerModal
      title={`${register.branchName}, ${register.registerName}, gün sonu`}
      onClose={close}
      onSubmit={submit}
      submitLabel="Kasayı kapat"
      busy={busy}
      error={error}
    >
      <p>
        {formatDayTr(date)} sonunda kasada olması gereken: <b className="gunluk-num">{formatTRY(expected)}</b>
      </p>
      <LedgerField
        label="Saydığınız nakit (₺)"
        value={text}
        onChange={setText}
        inputMode="decimal"
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-big gunluk-num"
        problem={counted === null ? 'Tutarı sayı olarak yazın, örneğin 1.250,50. Kasa boşsa 0 yazın.' : ''}
        showProblem={tried}
      />
      <p className="gunluk-note" role="status">
        {resultOf(expected, counted)}
      </p>
      <p className="gunluk-muted">
        Kapanınca bu güne ve öncesine bu kasadan yeni nakit kayıt ve taksitli satış girilmez. Kart, havale ve
        bankadan ödenen girilir.
      </p>
    </LedgerModal>
  );
}
