import React from 'react';

/** Planın ne kadarı ödendi: "3/9 taksit ödendi" ve ince çubuk. Çubuk kısmi ödemeyi de gösterir. */
export default function PlanProgress({ plan: { total, collected, instalmentCount, paidCount } }) {
  const width = total > 0 ? Math.min((collected / total) * 100, 100) : 0;
  return (
    <div className="taksit-progress">
      <span>
        {paidCount}/{instalmentCount} taksit ödendi
      </span>
      <div className="taksit-bar" aria-hidden="true">
        <div style={{ width: `${width}%` }} data-testid="plan-bar" />
      </div>
    </div>
  );
}
