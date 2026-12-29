import React from 'react';
import { PERIODS } from '../../utils/ledgerPeriods';

/**
 * Sık kullanılan dönemler, tek dokunuşla. range: { from, to }, seçili dönem basılı görünür.
 * names: gösterilecek dönemler (PERIODS anahtarları). onPick(range) seçilen dönemi bildirir;
 * clearable ise basılı döneme yeniden basmak iki ucu da boşaltır.
 */
export default function PeriodChips({ names, today, range, onPick, clearable = false }) {
  return (
    <div className="gunluk-chips" role="group" aria-label="Hazır dönemler">
      {names.map((name) => {
        const { label, rangeOf } = PERIODS[name];
        const period = rangeOf(today);
        const active = period.from === range.from && period.to === range.to;
        return (
          <button
            key={name}
            type="button"
            className="gunluk-chip"
            aria-pressed={active}
            onClick={() => onPick(active && clearable ? { from: '', to: '' } : period)}
          >
            {label}
          </button>
        );
      })}
    </div>
  );
}
