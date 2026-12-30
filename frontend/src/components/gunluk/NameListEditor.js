import React, { useId } from 'react';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import NamedButton from './NamedButton';

/** Banka ya da gider türü listesi. extraAction(item) satıra bir düğme daha ekler,
 * detailOf(item) adın altına yazılacak metindir. */
export default function NameListEditor({
  title,
  items,
  emptyText,
  addLabel,
  onAdd,
  onEdit,
  extraAction,
  detailOf,
}) {
  const titleId = useId();
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <h2 id={titleId}>{title}</h2>
      {items.length > 0 ? (
        <ul className="gunluk-lines">
          {activeFirst(items).map((item) => (
            <li key={item.id}>
              <span>
                <b className={item.active ? undefined : 'gunluk-muted'}>{itemName(item)}</b>
                {detailOf?.(item) && <span className="gunluk-muted gunluk-under">{detailOf(item)}</span>}
              </span>
              {extraAction?.(item)}
              <NamedButton action="Düzenle" name={item.name} onClick={() => onEdit(item)} />
            </li>
          ))}
        </ul>
      ) : (
        <p className="gunluk-empty">{emptyText}</p>
      )}
      <button type="button" className="btn btn-outline-secondary" onClick={onAdd}>
        {addLabel}
      </button>
    </section>
  );
}
