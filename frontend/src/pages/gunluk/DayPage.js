import React, { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAdminToast } from '../../components/AdminToast';
import EmptyState from '../../components/EmptyState';
import ErrorState from '../../components/ErrorState';
import CloseDayModal from '../../components/gunluk/CloseDayModal';
import DayBook from '../../components/gunluk/DayBook';
import LedgerLoading from '../../components/gunluk/LedgerLoading';
import OpenButton from '../../components/gunluk/OpenButton';
import ReopenDayModal from '../../components/gunluk/ReopenDayModal';
import { useDayView } from '../../hooks/useDayView';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useNewEntryWindow } from '../../hooks/useNewEntryWindow';
import { formatDayTr, shiftIsoDate } from '../../utils/date';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { allRegisters, managesAny, whyCannotAdd, writableRegisters } from '../../utils/ledgerRegisters';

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

/** Bu güne neden kayıt eklenemediği; kasayı kendisi ekleyebilecek kişiye yolu gösterir. */
function NoAddReason({ branchId, date }) {
  const { me, setup } = useLedgerSetup();
  const reason = whyCannotAdd({ me, setup, date, branchId });
  if (!reason) return null;
  const { text, canSetUp } = reason;
  return (
    <p className="gunluk-muted">
      {text}
      {canSetUp === false && ' Yöneticinizden eklemesini isteyin.'}
      {canSetUp && (
        <>
          {' '}
          <Link to="/gunluk/magazalar">Mağazalar ve yetkiler ekranından ekleyin</Link>.
        </>
      )}
    </p>
  );
}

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
      <div className="gunluk-bar">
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
          ‹
        </button>
        <button
          type="button"
          className="btn btn-outline-secondary"
          aria-label="Sonraki gün"
          disabled={!!opening || date >= me.today}
          onClick={() => goTo(shiftIsoDate(date, 1))}
        >
          ›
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
          {setup.branches.length > 1 && (
            <select
              className="form-select"
              aria-label="Mağaza"
              disabled={!!opening}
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
              <OpenButton type="EXPENSE" className="btn-outline-secondary" opening={opening} onOpen={openNew}>
                Gider ekle
              </OpenButton>
              <OpenButton type="SALE" className="btn-primary" opening={opening} onOpen={openNew}>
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
  return allRegisters(setupData).length > 0 ? <DayScreen /> : <NoRegister />;
}
