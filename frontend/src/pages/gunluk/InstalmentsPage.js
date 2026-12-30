import React, { useRef } from 'react';
import EmptyState from '../../components/EmptyState';
import CollectionModal from '../../components/gunluk/CollectionModal';
import LedgerField from '../../components/gunluk/LedgerField';
import NoRegister from '../../components/gunluk/NoRegister';
import OpenButton from '../../components/gunluk/OpenButton';
import OpeningInstalmentModal from '../../components/gunluk/OpeningInstalmentModal';
import PlanList from '../../components/gunluk/PlanList';
import PlanWindow from '../../components/gunluk/PlanWindow';
import ReadResults from '../../components/gunluk/ReadResults';
import StoreSelect from '../../components/gunluk/StoreSelect';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { usePlansAddress } from '../../hooks/usePlansAddress';
import { usePlansClosedDay } from '../../hooks/usePlansClosedDay';
import { usePlansList } from '../../hooks/usePlansList';
import { useRefocus } from '../../hooks/useRefocus';
import { useSearchText } from '../../hooks/useSearchText';
import { useServerDay } from '../../hooks/useServerDay';
import { SEARCH_LIMIT } from '../../utils/ledgerFilters';
import { PLAN_STATES } from '../../utils/ledgerPlans';
import { allRegisters, writableRegisters, writableStores } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import './gunluk-taksit.css';

const OPENING = 'OPENING_INSTALMENT';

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
        <span className="gunluk-muted gunluk-sum-note">{totals.openCount} açık plan</span>
      </div>
      <div>
        <span className="gunluk-muted">Gecikmiş</span>
        <strong className="gunluk-num">{formatTRY(totals.overdue)}</strong>
        <span className="gunluk-muted gunluk-sum-note">{totals.overdueCount} planda</span>
      </div>
      <div>
        <span className="gunluk-muted">Bu ay beklenen</span>
        <strong className="gunluk-num">{formatTRY(totals.dueThisMonth)}</strong>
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

function InstalmentsScreen() {
  const { me, setup } = useLedgerSetup();
  const { today } = me;
  const { filters, change, paging, planId, openPlan, closePlan } = usePlansAddress();
  const { branchId } = filters;
  const list = usePlansList(filters, paging);
  const { closedDay, reload: reloadDay } = usePlansClosedDay();
  const heading = useRef(null);
  const refocus = useRefocus(() => heading.current);
  const reload = async () => {
    await Promise.all([list.reload(), reloadDay()]);
    refocus();
  };
  const { show, isOpen, element: openWindow } = useLedgerWindow(reload, { closedDay, shownDate: today });
  const { opening, askDay } = useServerDay({ pageKey: JSON.stringify([filters, planId]), isOpen });

  // Müşteri taksidi başka mağazada ödeyebilir; kişinin yazabildiği herhangi bir mağaza yeter.
  const canCollect = writableStores({ me, setup, date: today }).length > 0;
  const canAddOpening = writableRegisters({ me, setup, date: today, branchId }).some(
    ({ level }) => level === 'MANAGE'
  );
  const collect = (plan) =>
    askDay(plan.planId, (fresh) =>
      show(CollectionModal, { type: 'INSTALMENT_COLLECTION', plan, date: fresh.me.today })
    );
  const addOpening = () =>
    askDay(OPENING, (fresh) =>
      show(OpeningInstalmentModal, { type: OPENING, date: fresh.me.today, branchId })
    );

  return (
    <>
      <div className="gunluk-bar">
        <h1 ref={heading} tabIndex={-1}>
          Taksitler
        </h1>
        <div className="gunluk-bar gunluk-day-tools">
          <StoreSelect value={branchId} disabled={!!opening} onChange={(id) => change({ branchId: id })} />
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
      {/* Boş sonucu EmptyState kendisi duyurur. */}
      <p className="visually-hidden" role="status">
        {opening && 'Pencere açılıyor…'}
        {!opening &&
          list.data?.totalElements > 0 &&
          !list.stale &&
          `${list.data.totalElements} plan listelendi.`}
      </p>
      {list.data && <Totals totals={list.data.metadata.totals} stale={list.stale} />}
      <section className="gunluk-card" aria-label="Taksit planları">
        <PlanFilters filters={filters} onChange={change} />
        <ReadResults read={list} problemTitle="Taksitler yüklenemedi">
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

/** Taksitler: taksitli satışların ve devreden taksitlerin alacağı, vadeleri ve tahsilatları. */
export default function InstalmentsPage() {
  const setupData = useLedgerSetup();
  return allRegisters(setupData).length > 0 ? <InstalmentsScreen /> : <NoRegister title="Taksitler" />;
}
