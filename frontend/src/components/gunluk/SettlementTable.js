import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { settlementPreview } from '../../utils/ledgerAmount';
import { deductionText, settlementGross } from '../../utils/ledgerSettlements';
import { IN_TONE, OUT_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';

/** Bankanın yatan ödemeleri (BANK_SETTLEMENT satırları). onOpen(settlement) ödemenin içini açar. */
export default function SettlementTable({ settlements, onOpen, disabled = false }) {
  const { me } = useLedgerSetup();
  return (
    <div className="gunluk-scroll">
      <table className="gunluk-table gunluk-tight">
        <thead>
          <tr>
            <th>Yattığı gün</th>
            <th className="gunluk-right">Kart tutarı</th>
            <th className="gunluk-right">Banka kesintisi</th>
            <th className="gunluk-right gunluk-wide">Düşülen iade</th>
            <th className="gunluk-right">Hesaba geçen</th>
          </tr>
        </thead>
        <tbody>
          {settlements.map((settlement) => {
            const { id, date, amount, refundDeducted } = settlement;
            const gross = settlementGross(settlement);
            const day = formatShortDayTr(date, me.today);
            return (
              <tr key={id}>
                <td>
                  <button
                    type="button"
                    className="btn btn-link gunluk-cell-btn gunluk-num"
                    aria-label={`${day}, ${formatTRY(amount)} ödemesini aç`}
                    disabled={disabled}
                    onClick={() => onOpen(settlement)}
                  >
                    {day}
                  </button>
                </td>
                <td className="gunluk-num gunluk-right">{formatTRY(gross)}</td>
                <td className="gunluk-num gunluk-right">
                  <span className={OUT_TONE}>
                    {deductionText(settlementPreview(gross, amount, refundDeducted))}
                  </span>
                  {/* Telefonda iade sütunu yerine kesintinin altında durur. */}
                  {refundDeducted > 0 && (
                    <span className="gunluk-narrow gunluk-muted">
                      düşülen iade {formatTRY(refundDeducted)}
                    </span>
                  )}
                </td>
                <td className="gunluk-num gunluk-right gunluk-wide">
                  {refundDeducted > 0 ? formatTRY(refundDeducted) : '—'}
                </td>
                <td className={`gunluk-num gunluk-right ${IN_TONE}`}>
                  <b>{formatTRY(amount)}</b>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
