import React, { useId, useState } from 'react';

/**
 * Etiketli alan. problem, değerin o anki hatasıdır; yazılmış bir alandan çıkınca ya da
 * showProblem (kaydetme denendi) verilince alanın altında görünür. onChange yeni değeri alır.
 * invalidBy: birkaç alanın ortak hatası başka yerde yazıyorsa onun id'si.
 */
export default function LedgerField({
  label,
  hint,
  problem,
  showProblem = false,
  invalidBy,
  as: Control = 'input',
  className = '',
  value,
  onChange,
  onBlur,
  ...rest
}) {
  const id = useId();
  const [left, setLeft] = useState(false);
  const shown = problem && (showProblem || (left && value !== '')) ? problem : null;
  const describedBy = [hint && `${id}-hint`, shown && `${id}-problem`, invalidBy].filter(Boolean).join(' ');

  const leave = (event) => {
    // Düğmeye basılırken araya giren hata satırı düğmeyi kaydırır, tıklama boşa giderdi.
    if (!(event.relatedTarget instanceof HTMLButtonElement)) setLeft(true);
    onBlur?.(event);
  };

  return (
    <div className="gunluk-field">
      <label htmlFor={id}>{label}</label>
      <Control
        {...rest}
        id={id}
        className={`${Control === 'select' ? 'form-select' : 'form-control'} ${className}`.trim()}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        onBlur={leave}
        aria-invalid={shown || invalidBy ? true : undefined}
        aria-describedby={describedBy || undefined}
      />
      {hint && (
        <p id={`${id}-hint`} className="gunluk-muted">
          {hint}
        </p>
      )}
      {shown && (
        <p id={`${id}-problem`} className="gunluk-error">
          {shown}
        </p>
      )}
    </div>
  );
}
