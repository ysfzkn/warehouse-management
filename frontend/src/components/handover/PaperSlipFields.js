import React from 'react';

/**
 * "Bu çıkış için elle fiş yazılmıştı" kutusu ve fişin numarası. Çıkış tarihi formun kendi
 * alanındadır; kutu işaretlenince form onu boşaltır, çünkü fiş çoğunlukla günler sonra girilir.
 */
export default function PaperSlipFields({ checked, onToggle, slipNo, onSlipNoChange, error }) {
  return (
    <div className="border rounded-3 p-3 mb-3">
      <div className="form-check mb-0">
        <input
          id="paper-slip"
          type="checkbox"
          className="form-check-input"
          checked={checked}
          onChange={(e) => onToggle(e.target.checked)}
        />
        <label className="form-check-label" htmlFor="paper-slip">
          Bu çıkış için elle fiş yazılmıştı
        </label>
      </div>
      {checked && (
        <div className="mt-3">
          <SlipNoField value={slipNo} onChange={onSlipNoChange} error={error} required />
        </div>
      )}
    </div>
  );
}

export function SlipNoField({ value, onChange, error, required = false, disabled = false }) {
  return (
    <>
      <label className="form-label small mb-1" htmlFor="paper-slip-no">
        Fiş No {required && <span className="text-danger">*</span>}
      </label>
      <input
        id="paper-slip-no"
        type="text"
        className={`form-control ${error ? 'is-invalid' : ''}`}
        maxLength={50}
        autoComplete="off"
        value={value}
        disabled={disabled}
        aria-invalid={Boolean(error)}
        aria-describedby="paper-slip-no-error paper-slip-no-help"
        onChange={(e) => onChange(e.target.value)}
      />
      <div id="paper-slip-no-error" className="invalid-feedback">
        {error}
      </div>
      <div id="paper-slip-no-help" className="form-text">
        Farklı koçanlarda aynı numara varsa seriyi de yazın.
      </div>
    </>
  );
}
