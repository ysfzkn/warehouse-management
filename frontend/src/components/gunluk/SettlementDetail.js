import React, { useCallback, useEffect, useState } from 'react';
import { freshlyLoaded, useLedgerSave } from '../../hooks/useLedgerSave';
import { formatDayTr } from '../../utils/date';
import { settlementPreview } from '../../utils/ledgerAmount';
import { errorMessage, isMissing, ledgerApi } from '../../utils/ledgerApi';
import { countText, deductionText } from '../../utils/ledgerSettlements';
import { IN_TONE, OUT_TONE, SALE_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import { useAdminToast } from '../AdminToast';
import EntryHistory, { formatLedgerTime } from './EntryHistory';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';
import SalesTable from './SalesTable';

const GONE = 'Bu ödeme geri alınmış ya da artık görme yetkiniz yok.';
const UNDO = 'Ödemeyi geri al';

function Figure({ label, tone = '', children }) {
  return (
    <li>
      <span>{label}</span> <span className={`gunluk-num ${tone}`.trim()}>{children}</span>
    </li>
  );
}

function Contents({ settlement: { entry, gross, sales, cancellable }, onUndo }) {
  const { amount, refundDeducted, cancelledAt, cancelledBy, cancelReason } = entry;
  // Taksit tahsilatı ve devreden alacak satış değildir; içinde varsa toplam satış renginde yazılmaz.
  const onlySales = sales.length > 0 && sales.every(({ type }) => type === 'SALE');
  return (
    <>
      {cancelledAt && (
        <p className="gunluk-note">
          {cancelledBy} bu ödemeyi geri aldı, {formatLedgerTime(cancelledAt)}. Sebep: {cancelReason}
        </p>
      )}
      <p>Yattığı gün: {formatDayTr(entry.date)}</p>
      <ul className="gunluk-lines">
        <Figure label="Kart tutarı" tone={onlySales ? SALE_TONE : ''}>
          {formatTRY(gross)}
        </Figure>
        <Figure label="Banka kesintisi" tone={OUT_TONE}>
          {deductionText(settlementPreview(gross, amount, refundDeducted))}
        </Figure>
        {refundDeducted > 0 && <Figure label="Düşülen iade">{formatTRY(refundDeducted)}</Figure>}
        <Figure label="Hesaba geçen" tone={IN_TONE}>
          <b>{formatTRY(amount)}</b>
        </Figure>
      </ul>
      {sales.length > 0 && <SalesTable sales={sales} />}
      <div className="gunluk-bar">
        <span className="gunluk-muted gunluk-grow">
          {entry.createdBy} işledi, {formatLedgerTime(entry.createdAt)}
        </span>
        {cancellable && (
          <button type="button" className="btn btn-outline-secondary" onClick={onUndo}>
            {UNDO}
          </button>
        )}
      </div>
      <EntryHistory key={entry.version} entryId={entry.id} />
    </>
  );
}

function LoadProblem({ problem, onRetry }) {
  if (isMissing(problem)) return <p className="gunluk-note">{GONE}</p>;
  return (
    <div className="gunluk-bar gunluk-muted" role="alert">
      {errorMessage(problem)}
      <button type="button" className="btn btn-outline-secondary" onClick={onRetry}>
        Yeniden dene
      </button>
    </div>
  );
}

/**
 * Bir banka ödemesinin içi: rakamlar, kapattığı kayıtlar, geçmiş ve sebep yazarak geri alma.
 * entry: ödemenin BANK_SETTLEMENT satırı. Geri alma yetkisini sunucunun cancellable alanı söyler.
 * Yönetici olmayan, geri alınmış ödemeyi okuyamaz (404); bu yüzden başarıdan sonra yeniden okunmaz.
 */
export default function SettlementDetail({ entry, onSaved, onClose, onReload }) {
  const { id, bankName } = entry;
  const toast = useAdminToast();
  const { busy, error, setError, save, close, mayBeSaved } = useLedgerSave({ onClose, onReload });
  const [settlement, setSettlement] = useState(null);
  const [problem, setProblem] = useState(null);
  const [undoing, setUndoing] = useState(false);
  const [reason, setReason] = useState('');
  const [tried, setTried] = useState(false);

  const load = useCallback(async () => {
    setProblem(null);
    try {
      setSettlement(await ledgerApi.settlement(id));
    } catch (err) {
      setProblem(err);
    }
  }, [id]);
  useEffect(() => {
    load();
  }, [load]);

  const askUndo = (asking) => {
    setError(null);
    setTried(false);
    setUndoing(asking);
  };

  const recheck = async () => {
    let fresh;
    try {
      [fresh] = await Promise.all([ledgerApi.settlement(id), onReload()]);
    } catch (err) {
      if (!isMissing(err)) return; // Sunucunun söylediği ve yazılan sebep pencerede kalır.
      if (mayBeSaved()) toast.success('Ödeme geri alındı.');
      else toast.info(GONE);
      onClose();
      return;
    }
    setSettlement(fresh);
    if (fresh.entry.cancelledAt) askUndo(false);
    else if (!fresh.cancellable) setUndoing(false);
    else if (fresh.entry.version !== settlement.entry.version) {
      setError(freshlyLoaded('. Hâlâ gerekiyorsa yeniden geri alın.'));
    }
  };

  const undo = async () => {
    setTried(true);
    if (!reason.trim()) return;
    const { version } = settlement.entry;
    const undone = await save(() => ledgerApi.cancelSettlement(id, { reason: reason.trim(), version }), {
      unansweredMessage:
        'Geri alınıp alınmadığı öğrenilemedi. Yeniden basmanız güvenlidir, ödeme iki kez geri alınmaz.',
      recheck,
    });
    if (!undone) return;
    toast.success(`Ödeme geri alındı. ${countText(undone.sales)} yeniden bankada bekliyor.`);
    onSaved();
  };

  const closeWindow = () => {
    close();
    // Arkadaki satır artık olmayan bir ödemeyi gösteriyor olabilir.
    if (problem || settlement?.entry.cancelledAt) onReload();
  };

  const step = undoing
    ? { title: UNDO, onClose: () => askUndo(false), onSubmit: undo, submitLabel: UNDO }
    : { title: `${bankName} ödemesi`, onClose: closeWindow };
  return (
    <LedgerModal {...step} busy={busy} error={error}>
      {!settlement && !problem && (
        <p className="gunluk-muted" role="status">
          Yükleniyor…
        </p>
      )}
      {problem && <LoadProblem problem={problem} onRetry={load} />}
      {settlement && !undoing && <Contents settlement={settlement} onUndo={() => askUndo(true)} />}
      {undoing && (
        <>
          <p>
            {countText(settlement.sales)} yeniden bankada bekliyor olacak.
            {settlement.entry.commission > 0 &&
              ` ${formatTRY(settlement.entry.commission)} banka kesintisi giderden çıkar.`}{' '}
            Ödeme silinmez, geri alındığı geçmişte görünür.
          </p>
          <LedgerField
            label="Geri alma sebebi"
            value={reason}
            onChange={setReason}
            maxLength={300}
            autoComplete="off"
            problem={reason.trim() ? '' : 'Ödemeyi neden geri aldığınızı yazın.'}
            showProblem={tried}
          />
        </>
      )}
    </LedgerModal>
  );
}
