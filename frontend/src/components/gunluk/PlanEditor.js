import React, { useState } from 'react';
import '../../pages/gunluk/gunluk-taksit.css';
import { formatIsoDateTr } from '../../utils/date';
import { moveDueDate } from '../../utils/ledgerPlans';
import { formatTRY } from '../../utils/money';
import LedgerField from './LedgerField';

function PaidRow({ row: { seq, dueDate, amount } }) {
  return (
    <li className="taksit-paid-row">
      <span>{seq}. taksit</span> <span className="gunluk-num">{formatIsoDateTr(dueDate)}</span>{' '}
      <span className="gunluk-num">₺{amount}</span> <span className="gunluk-tag gunluk-tag-done">Ödendi</span>
    </li>
  );
}

function Total({ check: { sum, difference }, total }) {
  return (
    <div className="taksit-total" aria-live="polite">
      <span>Taksitlerin toplamı</span> <b className="gunluk-num">{formatTRY(sum)}</b>
      <p className={difference === 0 ? 'gunluk-muted' : 'gunluk-error'}>
        {difference === null && 'Bütün tutarları yazınca toplam burada denetlenir.'}
        {difference === 0 && 'Toplam tutuyor.'}
        {difference > 0 && `${formatTRY(total)} olmalı, ${formatTRY(difference)} fazla.`}
        {difference < 0 && `${formatTRY(total)} olmalı, ${formatTRY(-difference)} eksik.`}
      </p>
    </div>
  );
}

/**
 * Taksitlerin vade ve tutarlarını düzenleme. rows: planRowsOf sonucu; check: checkPlan(rows, total)
 * sonucu; onChange(yeni satırlar). Tamamen ödenmiş satır yalnızca okunur. showProblems, kaydetme
 * denendikten sonra bütün sorunları gösterir.
 */
export default function PlanEditor({ rows, total, check, onChange, showProblems = false }) {
  const [shiftNext, setShiftNext] = useState(true);
  const changeAmount = (index, amount) =>
    onChange(rows.map((row, position) => (position === index ? { ...row, amount } : row)));
  return (
    <div className="taksit-editor">
      {rows.length > 1 && (
        <label className="gunluk-check">
          <input
            type="checkbox"
            className="form-check-input"
            checked={shiftNext}
            onChange={(event) => setShiftNext(event.target.checked)}
          />
          Bir vadeyi değiştirince sonraki vadeleri de kaydır
        </label>
      )}
      <ol className="taksit-rows" aria-label="Taksitler">
        {rows.map((row, index) =>
          row.locked ? (
            <PaidRow key={row.seq} row={row} />
          ) : (
            <li key={row.seq}>
              <LedgerField
                label={`${row.seq}. vade`}
                type="date"
                value={row.dueDate}
                onChange={(date) => onChange(moveDueDate(rows, index, date, shiftNext))}
                problem={check.rows[index].dueDate}
                showProblem={showProblems}
              />
              <LedgerField
                label={`${row.seq}. tutar (₺)`}
                inputMode="decimal"
                autoComplete="off"
                className="gunluk-num"
                value={row.amount}
                onChange={(amount) => changeAmount(index, amount)}
                hint={row.paid > 0 ? `${formatTRY(row.paid)} ödendi` : undefined}
                problem={check.rows[index].amount}
                showProblem={showProblems}
              />
            </li>
          )
        )}
      </ol>
      <Total check={check} total={total} />
    </div>
  );
}
