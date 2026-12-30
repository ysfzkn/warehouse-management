import React from 'react';
import { formatLedgerTime } from './EntryHistory';

const doneText = ({ checkedAt, checkedBy }) =>
  checkedBy ? `${checkedBy} kontrol etti, ${formatLedgerTime(checkedAt)}` : 'Kontrol edildi';

/** Satırda kutu ya da işaret çıkar mı; listede hiç yoksa sütunu da çizilmez. */
export const hasMark = ({ checkable, checkedAt, cancelledAt }) => !cancelledAt && !!(checkable || checkedAt);

/**
 * Satırın "kontrol edildi" işareti. İşaretleyebilen kişiye kutu, başkasına yalnızca yapılmış işaret
 * çıkar; ikisi de aynı yeri kaplar. name satırın adı, onCheck(entry, checked).
 */
export default function CheckMark({ entry, name, onCheck }) {
  const { checkable, checkedAt } = entry;
  if (!hasMark(entry)) return <span className="gunluk-tick" />;
  if (!checkable) {
    return (
      <span className="gunluk-tick" title={doneText(entry)}>
        <i className="fas fa-check gunluk-tick-done" aria-hidden="true" />
        <span className="visually-hidden">{doneText(entry)}</span>
      </span>
    );
  }
  return (
    <label className="gunluk-tick" title={checkedAt ? doneText(entry) : 'Kontrol edildi olarak işaretle'}>
      <input
        type="checkbox"
        className="form-check-input"
        aria-label={`${name}, kontrol edildi`}
        checked={!!checkedAt}
        onChange={(event) => onCheck(entry, event.target.checked)}
      />
    </label>
  );
}
