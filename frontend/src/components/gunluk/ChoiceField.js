import React, { useId } from 'react';

/**
 * Seçeneklerin hepsi görünen tek seçim. options: { id, name }[]; value ve onChange metinle çalışır.
 * Seçenek yoksa emptyText ne yapılacağını söyler. columns: geniş ekranda yan yana duran seçenek sayısı.
 */
export default function ChoiceField({
  label,
  options,
  value,
  onChange,
  disabled = false,
  problem,
  showProblem = false,
  emptyText,
  columns = 3,
}) {
  const id = useId();
  const shown = showProblem && problem ? problem : null;
  return (
    <div
      className="gunluk-field"
      role="radiogroup"
      tabIndex={-1}
      aria-labelledby={`${id}-label`}
      aria-describedby={shown ? `${id}-problem` : undefined}
      aria-invalid={shown ? true : undefined}
    >
      <span id={`${id}-label`} className="gunluk-label">
        {label}
      </span>
      {options.length > 0 ? (
        <div className={`gunluk-choices gunluk-choices-${columns}`}>
          {options.map((option) => (
            <label key={option.id}>
              <input
                type="radio"
                name={id}
                value={option.id}
                checked={value === String(option.id)}
                onChange={(event) => onChange(event.target.value)}
                disabled={disabled}
              />
              <span>{option.name}</span>
            </label>
          ))}
        </div>
      ) : (
        <p className="gunluk-muted">{emptyText}</p>
      )}
      {shown && (
        <p id={`${id}-problem`} className="gunluk-error">
          {shown}
        </p>
      )}
    </div>
  );
}
