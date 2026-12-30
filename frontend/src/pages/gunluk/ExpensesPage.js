import React, { useId, useRef, useState } from 'react';
import DateRange from '../../components/gunluk/DateRange';
import EntryRow from '../../components/gunluk/EntryRow';
import ExpenseBars from '../../components/gunluk/ExpenseBars';
import NoAddReason from '../../components/gunluk/NoAddReason';
import NoRegister from '../../components/gunluk/NoRegister';
import OpenButton from '../../components/gunluk/OpenButton';
import PeriodChips from '../../components/gunluk/PeriodChips';
import ReadResults from '../../components/gunluk/ReadResults';
import StoreSelect from '../../components/gunluk/StoreSelect';
import { useEntryList } from '../../hooks/useEntryList';
import { useLedgerAddress } from '../../hooks/useLedgerAddress';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useNewEntryWindow } from '../../hooks/useNewEntryWindow';
import { useRefocus } from '../../hooks/useRefocus';
import { isReversedRange, monthName, monthToDate } from '../../utils/date';
import { ledgerApi } from '../../utils/ledgerApi';
import { allRegisters, writableRegisters } from '../../utils/ledgerRegisters';
import { OUT_TONE, outgoingTRY } from '../../utils/ledgerTones';

const askSummary = (query) => ledgerApi.expenseSummary(query);
const askDay = (query) => ledgerApi.day(query);

/** Adreste tek uç varsa öteki, onun ayının başı ya da bugündür; ikisi de yoksa içinde bulunulan ay. */
const periodOf = ({ from, to }, today) => ({
  from: from ?? monthToDate(to ?? today).from,
  to: to ?? today,
});

function Spent({ summary, branchId }) {
  const titleId = useId();
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <h2 id={titleId}>Neye harcandı</h2>
      <ReadResults read={summary} problemTitle="Dağılım yüklenemedi">
        {({ total, lines }) => (
          <>
            {lines.length > 0 ? (
              <ExpenseBars total={total} lines={lines} />
            ) : (
              <p className="gunluk-empty">Bu dönemde gider yok.</p>
            )}
            {!branchId && lines.some(({ categoryId }) => !categoryId) && (
              <p className="gunluk-muted">
                Banka kesintisi seçilen bir gider türü değildir: yatan para işlenince kendiliğinden yazılır,
                ödemeler listesinde yer almaz.
              </p>
            )}
          </>
        )}
      </ReadResults>
      {!!branchId && (
        <p className="gunluk-muted">
          Banka kesintisi mağazalara bölünmez, yalnızca “Tüm mağazalar” görünümünde yer alır.
        </p>
      )}
    </section>
  );
}

function Payments({ payments, branchId, canAdd, disabled, onOpen }) {
  const titleId = useId();
  const { data, stale } = payments;
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <div className="gunluk-bar">
        <h2 id={titleId}>Ödemeler</h2>
        {data && !stale && <span className="gunluk-tag">{data.totalElements} kayıt</span>}
      </div>
      <ReadResults read={payments} problemTitle="Ödemeler yüklenemedi">
        {({ content, totalElements }) =>
          totalElements > 0 ? (
            <ul className="gunluk-rows gunluk-rows-flush">
              {content.map((entry) => (
                <li key={entry.id}>
                  <EntryRow entry={entry} onOpen={onOpen} disabled={disabled} branchId={branchId} withDay />
                </li>
              ))}
            </ul>
          ) : (
            <p className="gunluk-empty">
              Bu dönemde gider girilmemiş.{canAdd && ' “Gider ekle” ile başlayın.'}
            </p>
          )
        }
      </ReadResults>
    </section>
  );
}

function ExpensesScreen() {
  const { me, setup } = useLedgerSetup();
  const { today } = me;
  const { filters, change, paging } = useLedgerAddress();
  const branchId = filters.branchId ?? null;
  const period = periodOf(filters, today);
  const reversed = isReversedRange(period);
  const query = reversed ? null : { ...period, ...(branchId && { branchId }) };

  const summary = useLedgerRead(askSummary, query);
  const payments = useEntryList(query && { type: 'EXPENSE', ...query }, paging);
  // Yalnızca bugün hangi kasaların kapandığı için; okunamazsa eklemeyi sunucu denetler.
  const day = useLedgerRead(askDay, { date: today });
  const lockedIds = ((!day.stale && day.data?.registers) || [])
    .filter(({ locked }) => locked)
    .map(({ registerId }) => registerId);

  const [resets, setResets] = useState(0);
  const heading = useRef(null);
  const refocus = useRefocus(() => heading.current);
  const reload = async () => {
    await Promise.all([summary.reload(), payments.reload(), day.reload()]);
    refocus();
  };
  const {
    show,
    openEntry,
    isOpen,
    element: openWindow,
  } = useLedgerWindow(reload, { closedDay: { date: today, registerIds: lockedIds } });
  const { opening, openNew } = useNewEntryWindow({
    pickedDate: null,
    branchId,
    // Yeni gider bugüne yazılır; gösterilen dönem başkaysa bildirim yazıldığı günü söyler.
    show: (Modal, props) => show(Modal, { ...props, shownDate: period.to }),
    isOpen,
  });
  // Yöneten kişi, bugün kapalı kasaya pencerede geçmiş bir gün seçerek de yazabilir.
  const canAdd = writableRegisters({ me, setup, date: today, branchId }).some(
    ({ id, level }) => level === 'MANAGE' || !lockedIds.includes(id)
  );

  const month = monthName(period, today);
  const title = month ? `${month} giderleri` : 'Seçilen dönemin giderleri';
  return (
    <>
      <div className="gunluk-bar">
        <h1 ref={heading} tabIndex={-1}>
          {reversed ? 'Giderler' : title}
          {!reversed && summary.data && !summary.stale && (
            <>
              : <span className={`gunluk-num ${OUT_TONE}`}>{outgoingTRY(summary.data.total)}</span>
            </>
          )}
        </h1>
        <div className="gunluk-bar gunluk-day-tools">
          <StoreSelect
            value={branchId}
            disabled={!!opening}
            onChange={(id) => change({ ...filters, branchId: id })}
          />
          {canAdd && (
            <OpenButton type="EXPENSE" className="btn-primary" opening={opening} onOpen={openNew}>
              <i className="fas fa-plus me-2" aria-hidden="true" />
              Gider ekle
            </OpenButton>
          )}
        </div>
      </div>
      <p className="visually-hidden" role="status">
        {opening && 'Pencere açılıyor…'}
      </p>
      {!canAdd && <NoAddReason branchId={branchId} date={today} />}

      <div className="gunluk-bar gunluk-range gunluk-period">
        <DateRange
          key={resets}
          range={period}
          max={today}
          required
          onRange={(range) => change({ ...filters, ...range })}
        />
        <PeriodChips
          names={['month', 'lastMonth', 'year']}
          today={today}
          range={period}
          onPick={(range) => {
            setResets((count) => count + 1); // Yazılmakta olan tarih seçilen dönemin üstüne gelmesin.
            // Bu ay adrese yazılmaz: ay değişince sayfa da yeni aya geçsin.
            const thisMonth = range.to === today && range.from === monthToDate(today).from;
            change(thisMonth ? { branchId } : { ...filters, ...range });
          }}
        />
      </div>
      {!reversed && (
        <>
          <Spent summary={summary} branchId={branchId} />
          <Payments
            payments={payments}
            branchId={branchId}
            canAdd={canAdd}
            disabled={!!opening}
            onOpen={openEntry}
          />
        </>
      )}
      {openWindow}
    </>
  );
}

/** Giderler: seçili dönemde neye harcandığı ve gider kayıtları. */
export default function ExpensesPage() {
  const setupData = useLedgerSetup();
  return allRegisters(setupData).length > 0 ? <ExpensesScreen /> : <NoRegister title="Giderler" />;
}
