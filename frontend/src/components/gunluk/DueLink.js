import React from 'react';
import { Link } from 'react-router-dom';
import { formatTRY } from '../../utils/money';

/** Geciken ve bugün vadesi gelen taksitler, tek satır; yoksa çizilmez. due: DayViewDto.dueInstalments.
 * branchId: sayıların ait olduğu mağaza, yoksa null; açılan liste de onunla süzülür. */
export default function DueLink({ due, branchId = null }) {
  const { overdueCount = 0, overdueAmount, todayCount = 0, todayAmount } = due ?? {};
  if (!overdueCount && !todayCount) return null;
  return (
    <Link to={`/gunluk/taksitler?state=DUE${branchId ? `&branchId=${branchId}` : ''}`} className="gunluk-due">
      <i className="fas fa-calendar-check" aria-hidden="true" />
      <span className="gunluk-grow">
        {overdueCount > 0 && (
          <span>
            <b>{overdueCount} taksitli satışta gecikme var</b>, {formatTRY(overdueAmount)}
          </span>
        )}
        {overdueCount > 0 && todayCount > 0 && ' · '}
        {todayCount > 0 && (
          <span>
            <b>{todayCount} taksitli satışın vadesi bugün</b>, {formatTRY(todayAmount)}
          </span>
        )}
      </span>
      <span className="gunluk-due-go">Taksitlere git</span>
    </Link>
  );
}
