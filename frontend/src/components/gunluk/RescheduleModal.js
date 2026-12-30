import React, { useRef, useState } from 'react';
import { freshlyLoaded, useLedgerSave } from '../../hooks/useLedgerSave';
import { shiftIsoDate } from '../../utils/date';
import { amountText, parseAmount } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { checkPlan, instalmentsOf, planRowsOf } from '../../utils/ledgerPlans';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import { useAdminToast } from '../AdminToast';
import LedgerModal from './LedgerModal';
import PlanEditor from './PlanEditor';

const DONE = 'Vadeler değiştirildi.';

/** Peşinatın alınmayan kısmı; peşinat tahsilatı sonradan azaltılmış ya da iptal edilmişse olur. */
const missingDownOf = ({ instalments }) => {
  const down = instalments.find(({ seq }) => seq === 0);
  return down ? sumAmounts([down.amount, -down.paid]) : 0;
};

/** Peşinatın alınan kısmı taksitlerin toplamına girmez; alınmayanı sunucu peşinattan düşer, taksitlere eklenir. */
const totalOf = (plan) =>
  sumAmounts([
    missingDownOf(plan),
    ...plan.instalments.filter(({ seq }) => seq !== 0).map(({ amount }) => amount),
  ]);

/** Satışın taksiti satış gününden önce olamaz, alınmış peşinatla aynı güne de düşemez; devreden taksitte sınır yok. */
const earliestOf = ({ row, instalments }) => {
  if (row.type !== 'SALE') return undefined;
  const down = instalments.find(({ seq }) => seq === 0);
  return down?.paid > 0 ? shiftIsoDate(down.dueDate, 1) : row.date;
};

const samePlan = (rows, others) =>
  JSON.stringify(instalmentsOf(rows)) === JSON.stringify(instalmentsOf(others));

/** Alınmayan peşinatın açıklaması ve taksitlerin eksiğini son taksite ekleyen düğme. */
function MissingDown({ missing, short, onAdd }) {
  const note = useRef(null);
  return (
    <div className="gunluk-note">
      <p ref={note} tabIndex={-1} className="mb-0">
        Peşinatın {formatTRY(missing)} kadarı alınmadı; bu tutar taksitlere dağıtılmalı.
      </p>
      {short > 0 && (
        <button
          type="button"
          className="btn btn-outline-secondary mt-2"
          onClick={() => {
            onAdd();
            note.current.focus(); // Düğme kalkınca odak pencerenin dışına düşmesin.
          }}
        >
          Eksik {formatTRY(short)} tutarı son taksite ekle
        </button>
      )}
    </div>
  );
}

/**
 * Ödenmemiş taksitlerin vadelerini ve tutarlarını değiştirme; toplam aynı kalır. plan: PlanDetailDto.
 * Plan bu arada değiştiyse (tahsilat girildi) güncel hâli yüklenir ve yeniden onay beklenir.
 */
export default function RescheduleModal({ plan, onSaved, onClose, onReload }) {
  const toast = useAdminToast();
  const { busy, error, setError, save, close, mayBeSaved } = useLedgerSave({ onClose, onReload });
  const [current, setCurrent] = useState(plan);
  const [rows, setRows] = useState(() => planRowsOf(plan.instalments));
  const [tried, setTried] = useState(false);
  const total = totalOf(current);
  const check = checkPlan(rows, total, earliestOf(current));

  const missing = missingDownOf(current);
  const short = check.difference === null ? 0 : -check.difference;
  const addToLast = () =>
    setRows(
      rows.map((row, index) =>
        index === rows.length - 1
          ? { ...row, amount: amountText(sumAmounts([parseAmount(row.amount), short])) }
          : row
      )
    );

  const finish = () => {
    toast.success(DONE);
    onSaved();
  };

  const loadFresh = async () => {
    let fresh;
    try {
      [fresh] = await Promise.all([ledgerApi.plan(current.row.planId), onReload()]);
    } catch {
      return; // Sunucunun söylediği ve yazılanlar pencerede kalır.
    }
    const freshRows = planRowsOf(fresh.instalments);
    // Yanıtı kaybolan ilk deneme kaydedilmişse sürüm o yüzden eskidir.
    if (mayBeSaved() && samePlan(freshRows, rows)) {
      finish();
      return;
    }
    if (!fresh.reschedulable) {
      toast.warning('Plan siz açtıktan sonra değişti, vadeleri artık değiştirilemez.');
      onClose();
      return;
    }
    setCurrent(fresh);
    setRows(freshRows);
    setTried(false);
    setError(freshlyLoaded(', kontrol edip yeniden kaydedin.'));
  };

  /** Bu arada girilen ya da düzeltilen tahsilat gereken toplamı değiştirir; yazılanlar korunur. */
  const refreshPlan = async () => {
    try {
      const [fresh] = await Promise.all([ledgerApi.plan(current.row.planId), onReload()]);
      setCurrent(fresh);
      setRows((typed) =>
        planRowsOf(fresh.instalments).map((row, index) =>
          row.locked || !typed[index]
            ? row
            : { ...row, dueDate: typed[index].dueDate, amount: typed[index].amount }
        )
      );
    } catch {
      // Sunucunun söylediği ve yazılanlar pencerede kalır.
    }
  };

  const submit = async () => {
    setTried(true);
    if (check.any) return;
    const body = { version: current.entry.version, instalments: instalmentsOf(rows) };
    const saved = await save(() => ledgerApi.reschedulePlan(current.row.planId, body), {
      unansweredMessage: 'Vadelerin değişip değişmediği öğrenilemedi. Yeniden “Kaydet”e basmanız güvenlidir.',
      onStale: loadFresh,
      onRefused: refreshPlan,
    });
    if (saved) finish();
  };

  return (
    <LedgerModal title="Vadeleri değiştir" onClose={close} onSubmit={submit} busy={busy} error={error}>
      <p className="gunluk-muted">
        Ödenmemiş taksitlerin vadesini ve tutarını değiştirebilirsiniz. Toplam aynı kalmalıdır.
      </p>
      {missing > 0 && <MissingDown missing={missing} short={short} onAdd={addToLast} />}
      <PlanEditor rows={rows} total={total} check={check} onChange={setRows} showProblems={tried} />
    </LedgerModal>
  );
}
