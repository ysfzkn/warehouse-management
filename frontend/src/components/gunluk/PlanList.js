import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { dueText, planTitle } from '../../utils/ledgerPlans';
import { formatTRY } from '../../utils/money';
import NamedButton from './NamedButton';
import PlanProgress from './PlanProgress';

function NextDue({ plan, today }) {
  if (!plan.nextDueDate) return <span className="gunluk-tag gunluk-tag-done">Tamamı ödendi</span>;
  const due = dueText(plan, today);
  return (
    <>
      <span className="gunluk-muted gunluk-under">Sıradaki</span>{' '}
      <span className="gunluk-num">{formatShortDayTr(plan.nextDueDate, today)}</span>{' '}
      <b className="gunluk-num">{formatTRY(plan.nextDueAmount)}</b>{' '}
      {due && <span className="gunluk-tag gunluk-tag-wait">{due}</span>}
    </>
  );
}

/**
 * Taksit planları. onOpen(plan) ayrıntıyı, onCollect(plan) tahsilat penceresini açar; canCollect
 * değilse "Tahsil et" çıkmaz. opening: tahsilat penceresi beklenen planın düğme adı (useServerDay).
 */
export default function PlanList({ plans, branchId, canCollect, opening, onOpen, onCollect }) {
  const { me, setup } = useLedgerSetup();
  const withStore = !branchId && setup.branches.length > 1;
  return (
    <ul className="taksit-list">
      {plans.map((plan) => (
        <li key={plan.planId}>
          <div className="taksit-who">
            <button
              type="button"
              className="btn btn-link gunluk-cell-btn"
              aria-label={`${plan.customerName}, ${planTitle(plan)} planını aç`}
              disabled={!!opening}
              onClick={() => onOpen(plan)}
            >
              {plan.customerName}
            </button>
            <span className="gunluk-muted gunluk-under">
              {[planTitle(plan), withStore && plan.branchName, formatShortDayTr(plan.date, me.today)]
                .filter(Boolean)
                .join(' · ')}
            </span>
          </div>
          <PlanProgress plan={plan} />
          <div className="taksit-next">
            <NextDue plan={plan} today={me.today} />
          </div>
          <div className="taksit-remaining">
            <span className="gunluk-muted gunluk-under">Kalan</span>{' '}
            <b className="gunluk-num">{formatTRY(plan.remaining)}</b>
          </div>
          <div className="taksit-action">
            {canCollect && plan.remaining > 0 && (
              <NamedButton
                action="Tahsil et"
                name={plan.customerName}
                busy={opening === plan.planId}
                disabled={!!opening && opening !== plan.planId}
                onClick={() => onCollect(plan)}
              />
            )}
          </div>
        </li>
      ))}
    </ul>
  );
}
