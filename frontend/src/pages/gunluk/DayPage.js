import React, { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAdminToast } from '../../components/AdminToast';
import EmptyState from '../../components/EmptyState';
import ErrorState from '../../components/ErrorState';
import CashMoveModal from '../../components/gunluk/CashMoveModal';
import CloseDayModal from '../../components/gunluk/CloseDayModal';
import DayBook from '../../components/gunluk/DayBook';
import EntryModal from '../../components/gunluk/EntryModal';
import LedgerLoading from '../../components/gunluk/LedgerLoading';
import ReopenDayModal from '../../components/gunluk/ReopenDayModal';
import { useDayView } from '../../hooks/useDayView';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { formatDayTr, shiftIsoDate } from '../../utils/date';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { allRegisters, managesAny, writableRegisters } from '../../utils/ledgerRegisters';

function NoRegister() {
  const { me } = useLedgerSetup();
  const navigate = useNavigate();
  const canSetUp = managesAny(me);
  return (
    <>
      <h1>{formatDayTr(me.today)}</h1>
      <div className="gunluk-card">
        <EmptyState
          icon="fas fa-cash-register"
          title="Henüz kasa yok"
          description={
            canSetUp
              ? 'Kayıt girmek için bir mağaza ve o mağazada bir kasa gerekir. Önce onları ekleyin.'
              : 'Kayıt girmek için bir kasa gerekir. Yöneticinizden eklemesini isteyin.'
          }
          actionLabel={canSetUp ? 'Mağazalar ve yetkiler' : undefined}
          onAction={() => navigate('/gunluk/magazalar')}
        />
      </div>
    </>
  );
}

/** Kasası olan ama bu güne ekleyemeyen kişiye sebebi; yalnızca gören kişiye bir şey söylenmez. */
const whyNoAdd = ({ writable, recordsToday }) => {
  if (writable.length) return 'Bu günün kasaları kapandı. Kayıt eklemek için önce günü açmak gerekir.';
  return recordsToday ? 'Geçmiş güne yalnızca mağazayı yöneten kişi kayıt ekler.' : null;
};

function DayScreen() {
  const { me, setup, reload: reloadSetup } = useLedgerSetup();
  const toast = useAdminToast();
  // null: bugün gösterilir ve gün değişince ekran da geçer.
  const [pickedDate, setPickedDate] = useState(null);
  const [pickedBranch, setPickedBranch] = useState(null);
  const date = pickedDate ?? me.today;
  // Yetkisi kaldırılan mağaza seçili kalmasın.
  const branchId = setup.branches.some(({ id }) => id === pickedBranch) ? pickedBranch : null;

  const { day, stale, refreshing, error, reload } = useDayView({ date, branchId });
  const { show, openEntry, element: openWindow } = useLedgerWindow(reload);

  const lastToday = useRef(me.today);
  useEffect(() => {
    if (lastToday.current === me.today) return;
    lastToday.current = me.today;
    if (!pickedDate) toast.info(`Gün değişti, ${formatDayTr(me.today)} gösteriliyor.`);
  }, [me.today, pickedDate, toast]);

  const goTo = (target) => setPickedDate(target === me.today ? null : target);

  const writable = writableRegisters({ me, setup, date, branchId });
  // Elde hâlâ önceki günün yanıtı varsa kilitleri bu güne ait değildir.
  const registers = (!stale && day?.registers) || [];
  const lockedIds = registers.filter(({ locked }) => locked).map(({ registerId }) => registerId);
  const canAdd = writable.some(({ id }) => !lockedIds.includes(id));
  const addNote = whyNoAdd({
    writable,
    recordsToday: writableRegisters({ me, setup, date: me.today, branchId }).length > 0,
  });

  /** Gece yarısını geçmiş ekran dünün tarihiyle pencere açmasın diye önce sunucunun günü sorulur. */
  const preparing = useRef(false);
  const openNew = async (Modal, type, registerId) => {
    if (preparing.current) return;
    preparing.current = true;
    const fresh = (await reloadSetup()) ?? { me, setup };
    preparing.current = false;
    const target = pickedDate ?? fresh.me.today;
    if (!writableRegisters({ ...fresh, date: target, branchId }).length) {
      toast.warning('Bu güne kayıt ekleyebileceğiniz bir kasa kalmadı.');
      return;
    }
    show(Modal, { type, date: target, branchId, registerId });
  };

  return (
    <>
      <div className="gunluk-bar">
        <h1>{formatDayTr(date)}</h1>
        <button
          type="button"
          className="btn btn-outline-secondary"
          aria-label="Önceki gün"
          onClick={() => goTo(shiftIsoDate(date, -1))}
        >
          ‹
        </button>
        <button
          type="button"
          className="btn btn-outline-secondary"
          aria-label="Sonraki gün"
          disabled={date >= me.today}
          onClick={() => goTo(shiftIsoDate(date, 1))}
        >
          ›
        </button>
        {pickedDate && (
          <button type="button" className="btn btn-outline-secondary" onClick={() => goTo(me.today)}>
            Bugüne dön
          </button>
        )}
        <div className="gunluk-bar gunluk-day-tools">
          {setup.branches.length > 1 && (
            <select
              className="form-select"
              aria-label="Mağaza"
              value={branchId ?? ''}
              onChange={(event) => setPickedBranch(Number(event.target.value) || null)}
            >
              <option value="">Tüm mağazalar</option>
              {activeFirst(setup.branches).map((branch) => (
                <option key={branch.id} value={branch.id}>
                  {itemName(branch)}
                </option>
              ))}
            </select>
          )}
          {canAdd && (
            <>
              <button
                type="button"
                className="btn btn-outline-secondary"
                onClick={() => openNew(EntryModal, 'EXPENSE')}
              >
                Gider ekle
              </button>
              <button type="button" className="btn btn-primary" onClick={() => openNew(EntryModal, 'SALE')}>
                Satış ekle
              </button>
            </>
          )}
        </div>
      </div>
      {!canAdd && addNote && <p className="gunluk-muted">{addNote}</p>}

      {error && day && !stale && (
        <div className="gunluk-bar gunluk-muted" role="alert">
          Rakamlar yenilenemedi, güncel olmayabilir. {error}
          <button type="button" className="btn btn-outline-secondary" onClick={reload}>
            Yeniden dene
          </button>
        </div>
      )}
      {error && (!day || stale) && (
        <div className="gunluk-card">
          <ErrorState title="Gün yüklenemedi" description={error} onRetry={reload} />
        </div>
      )}
      {!day && !error && <LedgerLoading />}
      {day && !(stale && error) && (
        <div className="gunluk-day" aria-busy={refreshing}>
          <p className="gunluk-refreshing" role="status">
            {refreshing && <span className="gunluk-tag">Yenileniyor…</span>}
          </p>
          {/* Başka günün rakamları yenisi gelene kadar durur ama üzerlerinde işlem yapılamaz. */}
          <div
            className={`gunluk-day-body${stale ? ' gunluk-stale' : ''}`}
            inert={stale ? '' : undefined}
            data-testid="day-body"
          >
            <DayBook
              day={day}
              oneBranch={!!branchId}
              canAdd={canAdd}
              onOpen={openEntry}
              onDeposit={() => openNew(CashMoveModal, 'BANK_DEPOSIT')}
              registerPanel={{
                writableIds: writable.map(({ id }) => id),
                canTransfer: writableRegisters({ me, setup, date }).length > 1,
                onMove: (type, registerId) => openNew(CashMoveModal, type, registerId),
                onClose: (register) => show(CloseDayModal, { register, date: day.date }),
                onReopen: (register) => show(ReopenDayModal, { register }),
              }}
            />
          </div>
        </div>
      )}
      {openWindow}
    </>
  );
}

/** Bugün: bir günün satış, gider, kasa ve bankaya yatan hareketleri. Personelin asıl ekranı. */
export default function DayPage() {
  const setupData = useLedgerSetup();
  return allRegisters(setupData).length > 0 ? <DayScreen /> : <NoRegister />;
}
