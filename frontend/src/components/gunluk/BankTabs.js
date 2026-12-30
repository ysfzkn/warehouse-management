import React, { useId, useRef } from 'react';

/**
 * Sekmeler ve açık sekmenin içeriği (children). tabs: { id, name }[]. Sekme tuşu yalnızca açık
 * sekmede durur; aralarında ok, Home ve End tuşlarıyla geçilir.
 */
export default function BankTabs({ label, tabs, value, onChange, disabled = false, children }) {
  const base = useId();
  const buttons = useRef({});

  const onKeyDown = (event) => {
    const at = tabs.findIndex(({ id }) => id === value);
    const targets = {
      ArrowRight: at + 1,
      ArrowLeft: at - 1,
      Home: 0,
      End: tabs.length - 1,
    };
    if (!(event.key in targets)) return;
    event.preventDefault();
    const { id } = tabs[(targets[event.key] + tabs.length) % tabs.length];
    onChange(id);
    buttons.current[id].focus();
  };

  return (
    <>
      <div className="gunluk-tabs" role="tablist" aria-label={label}>
        {tabs.map(({ id, name }) => (
          <button
            key={id}
            ref={(button) => {
              buttons.current[id] = button;
            }}
            type="button"
            role="tab"
            id={`${base}-${id}`}
            aria-selected={id === value}
            aria-controls={id === value ? `${base}-panel` : undefined}
            tabIndex={id === value ? 0 : -1}
            disabled={disabled}
            onClick={() => onChange(id)}
            onKeyDown={onKeyDown}
          >
            {name}
          </button>
        ))}
      </div>
      <div className="gunluk-stack" role="tabpanel" id={`${base}-panel`} aria-labelledby={`${base}-${value}`}>
        {children}
      </div>
    </>
  );
}
