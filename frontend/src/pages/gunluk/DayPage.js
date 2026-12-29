import React, { useEffect, useRef, useState } from 'react';
import { useAdminToast } from '../../components/AdminToast';
import ErrorState from '../../components/ErrorState';
import CloseDayModal from '../../components/gunluk/CloseDayModal';
import { Day } from '../../components/gunluk/DateRange';
import DayBook from '../../components/gunluk/DayBook';
import LedgerLoading from '../../components/gunluk/LedgerLoading';
import NoAddReason from '../../components/gunluk/NoAddReason';
import NoRegister from '../../components/gunluk/NoRegister';
import OpenButton from '../../components/gunluk/OpenButton';
import RefreshProblem from '../../components/gunluk/RefreshProblem';
import ReopenDayModal from '../../components/gunluk/ReopenDayModal';
import StoreSelect from '../../components/gunluk/StoreSelect';
import { useDayView } from '../../hooks/useDayView';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useNewEntryWindow } from '../../hooks/useNewEntryWindow';
import { formatDayTr, shiftIsoDate } from '../../utils/date';
import { allRegisters, writableRegisters } from '../../utils/ledgerRegisters';

/** Aynı günün kısa süren yenilenmesi yanıp sönmesin; başka güne geçiş hemen belli olsun. */
const QUIET_MS = 400;
function RefreshingTag({ immediate }) {
  const [late, setLate] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setLate(true), QUIET_MS);
    return () => clearTimeout(timer);
  }, []);
  return (immediate || late) && <span className="gunluk-tag">Yenileniyor…</span>;
}

function DayScreen() {
  const { me, setup } = useLedgerSetup();
  const toast = useAdminToast();
  // null: bugün gösterilir ve gün değişince ekran da geçer.
  const [pickedDate, setPickedDate] = useState(null);
  const [pickedBranch, setPickedBranch] = useState(null);
  const date = pickedDate ?? me.today;
  // Yetkisi kaldırılan mağaza seçili kalmasın.
  const branchId = setup.branches.some(({ id }) => id === pickedBranch) ? pickedBranch : null;

  const { day, stale, refreshing, error, reload } = useDayView({ date, branchId });
  // Elde hâlâ önceki günün yanıtı varsa kilitleri bu güne ait değildir.
  const registers = (!stale && day?.registers) || [];
  const lockedIds = registers.filter(({ locked }) => locked).map(({ registerId }) => registerId);
  const {
    show,
    openEntry,
    isOpen,
    element: openWindow,
  } = useLedgerWindow(reload, { shownDate: date, closedDay: { date, registerIds: lockedIds } });
  const { opening, openNew } = useNewEntryWindow({ pickedDate, branchId, show, isOpen });

  const lastToday = useRef(me.today);
  useEffect(() => {
    if (lastToday.current === me.today) return;
    lastToday.current = me.today;
    if (!pickedDate) toast.info(`Gün değişti, ${formatDayTr(me.today)} gösteriliyor.`);
  }, [me.today, pickedDate, toast]);

  const heading = useRef(null);
  const goTo = (target) => {
    setPickedDate(target === me.today ? null : target);
    // Bugüne varınca basılan düğme kaybolur ya da kapanır; odak sayfanın başına düşmesin.
    if (target === me.today) heading.current.focus();
  };

  const writable = writableRegisters({ me, setup, date, branchId });
  const isUnlocked = ({ id }) => !lockedIds.includes(id);
  const canAdd = writable.some(isUnlocked);

  return (
    <>
      <div className="gunluk-bar gunluk-day-bar">
        <h1 ref={heading} tabIndex={-1}>
          {formatDayTr(date)}
        </h1>
        <button
          type="button"
          className="btn btn-outline-secondary"
          aria-label="Önceki gün"
          disabled={!!opening}
          onClick={() => goTo(shiftIsoDate(date, -1))}
        >
          <i className="fas fa-chevron-left" aria-hidden="true" />
        </button>
        <div className="gunluk-jump">
          <Day
            label="Güne git"
            value={date}
            max={me.today}
            required
            disabled={!!opening}
            onChange={(target) => {
              // max elle yazılan ileri tarihi durdurmaz.
              if (target <= me.today) setPickedDate(target === me.today ? null : target);
            }}
          />
        </div>
        <button
          type="button"
          className="btn btn-outline-secondary"
          aria-label="Sonraki gün"
          disabled={!!opening || date >= me.today}
          onClick={() => goTo(shiftIsoDate(date, 1))}
        >
          <i className="fas fa-chevron-right" aria-hidden="true" />
        </button>
        {pickedDate && (
          <button
            type="button"
            className="btn btn-outline-secondary"
            disabled={!!opening}
            onClick={() => goTo(me.today)}
          >
            Bugüne dön
          </button>
        )}
        <div className="gunluk-bar gunluk-day-tools">
          <StoreSelect value={branchId} disabled={!!opening} onChange={setPickedBranch} />
          {canAdd && (
            <>
              <OpenButton type="EXPENSE" className="btn-outline-secondary" opening={opening} onOpen={openNew}>
                <i className="fas fa-plus me-2" aria-hidden="true" />
                Gider ekle
              </OpenButton>
              <OpenButton type="SALE" className="btn-primary" opening={opening} onOpen={openNew}>
                <i className="fas fa-plus me-2" aria-hidden="true" />
                Satış ekle
              </OpenButton>
            </>
          )}
        </div>
      </div>
      <p className="visually-hidden" role="status">
        {day && !stale && `${formatDayTr(date)} gösteriliyor.`}
      </p>
      <p className="visually-hidden" role="status">
        {opening && 'Pencere açılıyor…'}
      </p>
      {!canAdd && <NoAddReason branchId={branchId} date={date} />}

      {error && day && !stale && <RefreshProblem error={error} onRetry={reload} />}
      {error && (!day || stale) && (
        <div className="gunluk-card">
          <ErrorState title="Gün yüklenemedi" description={error} onRetry={reload} />
        </div>
      )}
      {!day && !error && <LedgerLoading />}
      {day && !(stale && error) && (
        <div className="gunluk-day" aria-busy={refreshing}>
          <p className="gunluk-refreshing" role="status">
            {refreshing && <RefreshingTag immediate={stale} />}
          </p>
          {/* Başka günün rakamları yenisi gelene kadar durur ama üzerlerinde işlem yapılamaz. */}
          <div
            className={`gunluk-day-body${stale ? ' gunluk-stale' : ''}`}
            inert={stale ? '' : undefined}
            data-testid="day-body"
          >
            <DayBook
              day={day}
              branchId={branchId}
              canAdd={canAdd}
              onOpen={openEntry}
              onOpenNew={openNew}
              opening={opening}
              registerPanel={{
                writableIds: writable.map(({ id }) => id),
                canTransfer: writableRegisters({ me, setup, date }).filter(isUnlocked).length > 1,
                onMove: openNew,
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
  return allRegisters(setupData).length > 0 ? (
    <DayScreen />
  ) : (
    <NoRegister title={formatDayTr(setupData.me.today)} />
  );
}
