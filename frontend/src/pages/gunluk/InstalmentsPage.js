import React, { useRef } from 'react';
import { Link } from 'react-router-dom';
import EmptyState from '../../components/EmptyState';
import CollectionModal from '../../components/gunluk/CollectionModal';
import EntryRow from '../../components/gunluk/EntryRow';
import LedgerField from '../../components/gunluk/LedgerField';
import NoRegister from '../../components/gunluk/NoRegister';
import OpenButton from '../../components/gunluk/OpenButton';
import OpeningInstalmentModal from '../../components/gunluk/OpeningInstalmentModal';
import PlanList from '../../components/gunluk/PlanList';
import PlanWindow from '../../components/gunluk/PlanWindow';
import ReadResults from '../../components/gunluk/ReadResults';
import StoreSelect from '../../components/gunluk/StoreSelect';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { usePlansAddress } from '../../hooks/usePlansAddress';
import { usePlansClosedDay } from '../../hooks/usePlansClosedDay';
import { usePlansList } from '../../hooks/usePlansList';
import { useRefocus } from '../../hooks/useRefocus';
import { useSearchText } from '../../hooks/useSearchText';
import { useServerDay } from '../../hooks/useServerDay';
import { ledgerApi } from '../../utils/ledgerApi';
import { SEARCH_LIMIT } from '../../utils/ledgerFilters';
import { PLAN_STATES } from '../../utils/ledgerPlans';
import { allRegisters, writableRegisters, writableStores } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import './gunluk-taksit.css';

const OPENING = 'OPENING_INSTALMENT';
const COLLECTION = 'INSTALMENT_COLLECTION';
const RECENT = 5;

const askEntries = (query) => ledgerApi.entries(query);

const EMPTY = {
  OVERDUE: ['Geciken taksit yok', 'Vadesi geçip ödenmeyen taksitler burada görünür.'],
  DUE: [
    'Yaklaşan taksit yok',
    'Gecikmiş ya da önümüzdeki 7 gün içinde vadesi gelen taksitler burada görünür.',
  ],
  OPEN: ['Açık taksit planı yok', 'Bugün ekranında “Taksitli” olarak girilen satışlar burada görünür.'],
  CLOSED: ['Kapanan plan yok', 'Tamamı ödenen planlar burada görünür.'],
};

/** Süzgeç ve aramadan bağımsız, yalnızca seçili mağazaya bağlı toplamlar. */
function Totals({ totals, stale }) {
  return (
    <section
      className={`gunluk-card gunluk-sum taksit-sum${stale ? ' gunluk-stale' : ''}`}
      aria-label="Taksit toplamları"
    >
      <div>
        <span className="gunluk-muted">Toplam alacak</span>
        <strong className="gunluk-num">{formatTRY(totals.receivable)}</strong>
        <span className="gunluk-muted gunluk-sum-note">{totals.openCount} açık planın kalanı</span>
      </div>
      <div>
        <span className="gunluk-muted">Gecikmiş</span>
        <strong className="gunluk-num">{formatTRY(totals.overdue)}</strong>
        <span className="gunluk-muted gunluk-sum-note">{totals.overdueCount} planda vadesi geçti</span>
      </div>
      <div>
        <span className="gunluk-muted">Bu ay beklenen</span>
        <strong className="gunluk-num">{formatTRY(totals.dueThisMonth)}</strong>
        <span className="gunluk-muted gunluk-sum-note">Vadesi bu ay olan taksitler</span>
      </div>
    </section>
  );
}

function PlanFilters({ filters: { state, q }, onChange }) {
  const [text, setText] = useSearchText(q, (next) => onChange({ q: next }, { replace: true }));
  return (
    <div className="taksit-filters">
      <div className="gunluk-chips" role="group" aria-label="Hangi planlar">
        {Object.entries(PLAN_STATES).map(([id, label]) => (
          <button
            key={id}
            type="button"
            className="gunluk-chip"
            aria-pressed={id === state}
            onClick={() => onChange({ state: id })}
          >
            {label}
          </button>
        ))}
      </div>
      <LedgerField
        label="Ara"
        type="search"
        placeholder="Müşteri, telefon ya da ne satıldığı"
        maxLength={SEARCH_LIMIT}
        autoComplete="off"
        value={text}
        onChange={setText}
      />
    </div>
  );
}

function NoPlans({ filters: { state, q } }) {
  const [title, description] = q
    ? [
        'Aramanıza uyan plan yok',
        `“${PLAN_STATES[state]}” içinde arandı. Başka bir ad yazın ya da süzgeci değiştirin.`,
      ]
    : EMPTY[state];
  return <EmptyState compact title={title} description={description} />;
}

/** Son girilen tahsilatlar; hepsi Tüm hareketler ekranında süzülmüş hâlde durur. */
function RecentCollections({ read, branchId, opening, onOpen }) {
  const all = `/gunluk/hareketler?type=${COLLECTION}${branchId ? `&branchId=${branchId}` : ''}`;
  return (
    <section className="gunluk-card" aria-label="Son tahsilatlar">
      <h2>Son tahsilatlar</h2>
      <ReadResults read={read} problemTitle="Tahsilatlar yüklenemedi">
        {({ content, totalElements }) =>
          content.length > 0 ? (
            <>
              <ul className="gunluk-rows">
                {content.map((entry) => (
                  <li key={entry.id}>
                    <EntryRow
                      entry={entry}
                      branchId={branchId}
                      disabled={!!opening}
                      withDay
                      onOpen={onOpen}
                    />
                  </li>
                ))}
              </ul>
              {totalElements > content.length && (
                <Link to={all}>{totalElements} tahsilatın tümünü göster</Link>
              )}
            </>
          ) : (
            <EmptyState
              compact
              title="Henüz tahsilat yok"
              description="Müşteriden aldığınız parayı “Tahsilat ekle” ile yazın. Satış toplamına eklenmez."
            />
          )
        }
      </ReadResults>
    </section>
  );
}

function InstalmentsScreen() {
  const { me, setup } = useLedgerSetup();
  const { today } = me;
  const { filters, change, paging, planId, openPlan, closePlan } = usePlansAddress();
  const { branchId } = filters;
  const list = usePlansList(filters, paging);
  const recent = useLedgerRead(askEntries, {
    type: COLLECTION,
    ...(branchId && { branchId }),
    page: 0,
    size: RECENT,
  });
  const { closedDay, reload: reloadDay } = usePlansClosedDay();
  const heading = useRef(null);
  const refocus = useRefocus(() => heading.current);
  const reload = async () => {
    await Promise.all([list.reload(), recent.reload(), reloadDay()]);
    refocus();
  };
  const {
    show,
    openEntry,
    isOpen,
    element: openWindow,
  } = useLedgerWindow(reload, { closedDay, shownDate: today });
  const { opening, askDay } = useServerDay({ pageKey: JSON.stringify([filters, planId]), isOpen });

  // Müşteri taksidi başka mağazada ödeyebilir; kişinin yazabildiği herhangi bir mağaza yeter.
  const canCollect = writableStores({ me, setup, date: today }).length > 0;
  const canAdd = writableStores({ me, setup, date: today, branchId }).length > 0;
  const canAddOpening = writableRegisters({ me, setup, date: today, branchId }).some(
    ({ level }) => level === 'MANAGE'
  );
  const collect = (plan) =>
    askDay(plan.planId, (fresh) => show(CollectionModal, { type: COLLECTION, plan, date: fresh.me.today }));
  const addCollection = () =>
    askDay(COLLECTION, (fresh) =>
      show(CollectionModal, { type: COLLECTION, date: fresh.me.today, branchId })
    );
  const addOpening = () =>
    askDay(OPENING, (fresh) =>
      show(OpeningInstalmentModal, { type: OPENING, date: fresh.me.today, branchId })
    );

  return (
    <>
      <div className="gunluk-bar">
        <h1 ref={heading} tabIndex={-1}>
          Tahsilat
        </h1>
        <div className="gunluk-bar gunluk-day-tools">
          <StoreSelect value={branchId} disabled={!!opening} onChange={(id) => change({ branchId: id })} />
          {canAdd && (
            <OpenButton type={COLLECTION} className="btn-primary" opening={opening} onOpen={addCollection}>
              <i className="fas fa-plus me-2" aria-hidden="true" />
              Tahsilat ekle
            </OpenButton>
          )}
          {canAddOpening && (
            <OpenButton
              type={OPENING}
              className="btn-outline-secondary"
              opening={opening}
              onOpen={addOpening}
            >
              Devreden taksit ekle
            </OpenButton>
          )}
        </div>
      </div>
      <p className="gunluk-muted">
        Müşteriden aldığınız borç ve taksit ödemeleri. Yeni satış değildir, satış toplamına eklenmez.
      </p>
      {/* Boş sonucu EmptyState kendisi duyurur. */}
      <p className="visually-hidden" role="status">
        {opening && 'Pencere açılıyor…'}
        {!opening &&
          list.data?.totalElements > 0 &&
          !list.stale &&
          `${list.data.totalElements} plan listelendi.`}
      </p>
      <RecentCollections read={recent} branchId={branchId} opening={opening} onOpen={openEntry} />
      {list.data && <Totals totals={list.data.metadata.totals} stale={list.stale} />}
      <section className="gunluk-card" aria-label="Taksit planları">
        <h2>Taksit planları</h2>
        <PlanFilters filters={filters} onChange={change} />
        <ReadResults read={list} problemTitle="Taksit planları yüklenemedi">
          {({ content }) =>
            content.length > 0 ? (
              <PlanList
                plans={content}
                branchId={branchId}
                canCollect={canCollect}
                opening={opening}
                onOpen={(plan) => openPlan(plan.planId)}
                onCollect={collect}
              />
            ) : (
              <NoPlans filters={filters} />
            )
          }
        </ReadResults>
      </section>
      {planId && (
        <PlanWindow
          key={planId}
          planId={planId}
          closedDay={closedDay}
          onClose={closePlan}
          onReload={reload}
        />
      )}
      {openWindow}
    </>
  );
}

/** Tahsilat: müşteriden alınan para; altında taksit planlarının alacağı ve vadeleri. */
export default function InstalmentsPage() {
  const setupData = useLedgerSetup();
  return allRegisters(setupData).length > 0 ? <InstalmentsScreen /> : <NoRegister title="Tahsilat" />;
}
