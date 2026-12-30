import React, { useEffect, useId, useState } from 'react';
import { useCustomerSuggestions } from '../../hooks/useCustomerSuggestions';
import LedgerField from './LedgerField';

/**
 * Müşterinin adı ve telefonu: form.customerName, form.customerPhone. read içinde customerBody ve
 * gerekiyorsa customerProblem kullanılır.
 */

/** Kayıtlı hareketin müşteri alanları; yeni kayıtta customerForm(). */
export const customerForm = ({ customerName, customerPhone } = {}) => ({
  customerName: customerName ?? '',
  customerPhone: customerPhone ?? '',
});

export const customerBody = ({ customerName, customerPhone }) => ({
  customerName: customerName.trim() || null,
  customerPhone: customerPhone.trim() || null,
});

/** Zorunlu olduğu pencerede ad eksikse sebebi, yoksa boş metin. */
export const customerProblem = ({ customerName }) =>
  customerName.trim() ? '' : 'Müşterinin adını soyadını yazın.';

function NameField({ entryWindow, required }) {
  const { form, change, problems, tried, locked } = entryWindow;
  const listId = useId();
  // Yalnızca elle yazılan aranır; açılan kayıttaki ya da seçilen ad yeniden önerilmez.
  const [query, setQuery] = useState(null);
  const [active, setActive] = useState(-1);
  const people = useCustomerSuggestions(query);
  const open = people.length > 0;
  const optionId = (index) => `${listId}-${index}`;

  // Kısa ekranda liste kayar; ok tuşlarıyla gelinen öneri görünür kalsın.
  useEffect(() => {
    if (active >= 0) document.getElementById(`${listId}-${active}`)?.scrollIntoView?.({ block: 'nearest' });
  }, [active, listId]);

  const close = () => {
    setQuery(null);
    setActive(-1);
  };
  const choose = ({ name, phone }) => {
    change('customerName')(name);
    // Önerinin telefonu yoksa önceki kişininki de kalmasın.
    change('customerPhone')(phone ?? '');
    close();
  };
  const onKeyDown = (event) => {
    if (!open) return;
    const step = { ArrowDown: 1, ArrowUp: -1 }[event.key];
    if (step) {
      event.preventDefault();
      setActive((index) => {
        const next = index < 0 && step < 0 ? people.length - 1 : index + step;
        return (next + people.length) % people.length;
      });
    } else if (event.key === 'Enter' && people[active]) {
      event.preventDefault(); // Seçim, pencereyi kaydetmesin.
      choose(people[active]);
    } else if (event.key === 'Escape') {
      event.stopPropagation(); // Yalnızca liste kapanır, pencere değil.
      close();
    }
  };

  return (
    <div className="gunluk-combo">
      <LedgerField
        label={required ? 'Müşteri adı soyadı' : 'Müşteri adı soyadı (isteğe bağlı)'}
        value={form.customerName}
        onChange={(text) => {
          change('customerName')(text);
          setQuery(text);
          setActive(-1);
        }}
        onBlur={close}
        onKeyDown={onKeyDown}
        disabled={locked}
        problem={problems.customerName}
        showProblem={tried}
        maxLength={120}
        autoComplete="off"
        role="combobox"
        aria-autocomplete="list"
        aria-expanded={open}
        aria-controls={listId}
        aria-activedescendant={active >= 0 && open ? optionId(active) : undefined}
        aria-required={required || undefined}
      />
      <ul
        id={listId}
        className="gunluk-combo-list"
        role="listbox"
        aria-label="Müşteri önerileri"
        hidden={!open}
      >
        {people.map((person, index) => (
          // Klavye, odağın kaldığı ad alanından yönetir (aria-activedescendant).
          // eslint-disable-next-line jsx-a11y/click-events-have-key-events
          <li
            key={`${person.registered} ${person.name} ${person.phone}`}
            id={optionId(index)}
            role="option"
            aria-selected={index === active}
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => choose(person)}
          >
            <b>{person.name}</b> {person.phone && <span className="gunluk-muted">{person.phone}</span>}{' '}
            {person.registered && <span className="gunluk-combo-tag">Kayıtlı müşteri</span>}
          </li>
        ))}
      </ul>
      <p className="visually-hidden" role="status">
        {open && `${people.length} müşteri önerisi var, ok tuşlarıyla seçin.`}
      </p>
    </div>
  );
}

/** Ad yazılana kadar isteğe bağlı telefon da yer kaplamaz: sıradan satış kısa kalsın. */
export function CustomerFields({ entryWindow, required = false }) {
  const { form, change, problems, tried, locked } = entryWindow;
  const withPhone = required || !!form.customerName.trim() || !!form.customerPhone;
  return (
    <div className={`gunluk-customer${withPhone ? ' gunluk-customer-phone' : ''}`}>
      <NameField entryWindow={entryWindow} required={required} />
      {withPhone && (
        <LedgerField
          label="Telefon"
          type="tel"
          inputMode="tel"
          placeholder="05…"
          value={form.customerPhone}
          onChange={change('customerPhone')}
          disabled={locked}
          problem={problems.customerPhone}
          showProblem={tried}
          maxLength={20}
          autoComplete="off"
        />
      )}
    </div>
  );
}
