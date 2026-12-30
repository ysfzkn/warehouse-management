import React, { useState } from 'react';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useSearchText } from '../../hooks/useSearchText';
import { formatIsoDateTr } from '../../utils/date';
import { ledgerApi } from '../../utils/ledgerApi';
import { SEARCH_LIMIT } from '../../utils/ledgerFilters';
import { dueText, planTitle } from '../../utils/ledgerPlans';
import { formatTRY } from '../../utils/money';
import LedgerField from './LedgerField';
import ReadResults from './ReadResults';

const SHOWN = 10;
const askPlans = (query) => ledgerApi.plans(query);

function PlanChoice({ plan, today, withStore, onPick }) {
  const due = dueText(plan, today);
  return (
    <button type="button" className="taksit-choice" onClick={() => onPick(plan)}>
      <span>
        <b>{plan.customerName}</b>{' '}
        <span className="gunluk-muted gunluk-under">
          {[planTitle(plan), withStore && plan.branchName].filter(Boolean).join(' · ')}
        </span>{' '}
        <span className="gunluk-muted gunluk-under">
          Sıradaki: {formatIsoDateTr(plan.nextDueDate)}, {formatTRY(plan.nextDueAmount)}
        </span>{' '}
        {due && <span className="gunluk-tag gunluk-tag-wait">{due}</span>}
      </span>{' '}
      <span className="gunluk-right">
        <span className="gunluk-muted gunluk-under">Kalan</span>{' '}
        <b className="gunluk-num">{formatTRY(plan.remaining)}</b>
      </span>
    </button>
  );
}

/**
 * Tahsilat için açık plan arama; en eski vade üsttedir. Müşteri başka mağazadan almış olabilir, bu
 * yüzden görülen bütün mağazalarda aranır.
 */
export default function PlanPicker({ onPick }) {
  const { me, setup } = useLedgerSetup();
  const [q, setQ] = useState('');
  const [text, setText] = useSearchText(q, setQ);
  const plans = useLedgerRead(askPlans, { state: 'OPEN', ...(q && { q }), page: 0, size: SHOWN });
  return (
    <>
      <LedgerField
        label="Müşteri ara"
        type="search"
        placeholder="Ad, telefon ya da ne satıldığı"
        maxLength={SEARCH_LIMIT}
        autoComplete="off"
        value={text}
        onChange={setText}
      />
      <ReadResults read={plans} problemTitle="Taksit planları yüklenemedi">
        {({ content, totalElements }) =>
          content.length > 0 ? (
            <>
              <ul className="taksit-choices" aria-label="Açık taksit planları">
                {content.map((plan) => (
                  <li key={plan.planId}>
                    <PlanChoice
                      plan={plan}
                      today={me.today}
                      withStore={setup.branches.length > 1}
                      onPick={onPick}
                    />
                  </li>
                ))}
              </ul>
              {totalElements > content.length && (
                <p className="gunluk-muted">
                  {totalElements} plandan ilk {content.length} tanesi görünüyor. Ötekiler için arayın.
                </p>
              )}
            </>
          ) : (
            <p className="gunluk-empty" role="status">
              {q ? 'Aramanıza uyan açık taksit planı yok.' : 'Açık taksit planı yok.'}
            </p>
          )
        }
      </ReadResults>
    </>
  );
}
