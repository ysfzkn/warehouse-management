import React from 'react';
import { DEDUCT, RECORD_ONLY } from '../../utils/handover';

/** "22.12 Salı" */
const formatDay = (value) => {
  const date = new Date(value);
  // Türkçe yerel ayar yılsız tarihi "22/12" yazar.
  const day = [date.getDate(), date.getMonth() + 1].map((part) => String(part).padStart(2, '0')).join('.');
  return `${day} ${date.toLocaleDateString('tr-TR', { weekday: 'long' })}`;
};

const describeChange = ({ oldQuantity, newQuantity, change }) => {
  // Eski kayıtlar miktarları ayrı tutmaz, yalnızca farkı bilir.
  if (oldQuantity == null || newQuantity == null) {
    return `${change > 0 ? '+' : '−'}${Math.abs(change)} adet`;
  }
  return `${oldQuantity} → ${newQuantity}`;
};

const describeCorrection = (correction) =>
  `${formatDay(correction.at)}, ${describeChange(correction)}${correction.by ? ` (${correction.by})` : ''}`;

/**
 * Elle fişteki kalemin stoktan düşüp düşmeyeceği. Fiş girilene kadar stok elle düzeltilmişse hazır
 * seçim yapılmaz: hangisinin doğru olduğunu yalnızca kullanıcı bilir.
 */
export default function SlipStockChoice({
  line,
  /** Aynı ekranda tekil; seçim düğmelerini gruplar. */
  lineId,
  corrections,
  onChoose,
  /** Düzeltilen fişte yalnızca eklenen adet sorulur. */
  addedUnits,
  /** Seçim yapılmadan kaydedilmeye çalışıldı. */
  invalid = false,
  disabled = false,
}) {
  const { locked, stockDecision, deductedByOrder = 0 } = line;
  const asked = !locked && corrections.length > 0;
  const rest = line.quantity - deductedByOrder;

  const option = (value, label) => (
    <label className="form-check mb-0" htmlFor={`slip-${lineId}-${value}`}>
      <input
        id={`slip-${lineId}-${value}`}
        type="radio"
        name={`slip-${lineId}`}
        className="form-check-input"
        checked={stockDecision === value}
        disabled={locked || disabled}
        onChange={() => onChoose(value)}
      />
      <span className="form-check-label">{label}</span>
    </label>
  );

  if (!asked && deductedByOrder === 0) return null;
  return (
    <div className={`small border rounded-2 p-2 mt-1 ${invalid ? 'border-danger' : ''}`}>
      {locked && <div>Bu sipariş teslim edilirken stoktan düşmüştü.</div>}
      {!locked && deductedByOrder > 0 && (
        <div>
          {deductedByOrder} adedi bu sipariş teslim edilirken stoktan düşmüştü. Kalan {rest} adet{' '}
          {asked ? 'için seçin.' : 'stoktan düşer.'}
        </div>
      )}
      {asked && addedUnits > 0 && <div>Eklenen {addedUnits} adet için seçin.</div>}
      {asked && (
        <div className="text-warning-emphasis">
          Fiş tarihinden sonra stok elle değişmiş: {corrections.map(describeCorrection).join('; ')}
        </div>
      )}
      {(locked || asked) && (
        <fieldset className="mt-1">
          <legend className="visually-hidden">{line.name} stoktan düşülsün mü?</legend>
          {option(DEDUCT, 'Stoktan düş')}
          {option(
            RECORD_ONLY,
            locked ? 'Yalnızca makbuza yaz' : 'Stok zaten düzeltilmiş, yalnızca makbuza yaz'
          )}
        </fieldset>
      )}
      {invalid && (
        <div className="text-danger" role="alert">
          Birini seçin.
        </div>
      )}
    </div>
  );
}

/** Düzeltmeler okunamadığında; kayıt yine de sunucuda denetlenir. */
export function CorrectionsLoadError({ onRetry }) {
  return (
    <div
      role="alert"
      className="alert alert-warning py-2 px-3 small d-flex align-items-center justify-content-between gap-2 mt-3 mb-0"
    >
      <span>Stok düzeltmeleri yüklenemedi. Fiş tarihinden sonra stok elle değişmiş olabilir.</span>
      <button type="button" className="btn btn-sm btn-outline-secondary flex-shrink-0" onClick={onRetry}>
        Yeniden dene
      </button>
    </div>
  );
}
