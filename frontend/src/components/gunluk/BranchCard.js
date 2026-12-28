import React, { useId } from 'react';
import { formatIsoDateTr } from '../../utils/date';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { formatTRY } from '../../utils/money';
import NamedButton from './NamedButton';

/** Mağaza ve kasaları. onEdit ve onEditRegister verilmezse (yönetici değilse) yalnızca kasa eklenir. */
export default function BranchCard({ branch, onEdit, onAddRegister, onEditRegister }) {
  const titleId = useId();
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <div className="gunluk-bar">
        <h2 id={titleId} className="gunluk-grow">
          {itemName(branch)}
        </h2>
        {onEdit && <NamedButton action="Düzenle" name={branch.name} onClick={onEdit} />}
      </div>
      {branch.registers.length > 0 ? (
        <ul className="gunluk-lines">
          {activeFirst(branch.registers).map((register) => (
            <li key={register.id}>
              <span>
                <b className={register.active ? undefined : 'gunluk-muted'}>{itemName(register)}</b>
                <br />
                <span className="gunluk-muted">
                  Açılış nakdi <span className="gunluk-num">{formatTRY(register.openingCash)}</span>,{' '}
                  {formatIsoDateTr(register.openingDate)}
                </span>
              </span>
              {onEditRegister && (
                <NamedButton action="Düzenle" name={register.name} onClick={() => onEditRegister(register)} />
              )}
            </li>
          ))}
        </ul>
      ) : (
        <p className="gunluk-empty">Henüz kasa yok. Kayıt girmek için bir kasa ekleyin.</p>
      )}
      {branch.active ? (
        <NamedButton action="Kasa ekle" name={branch.name} onClick={onAddRegister} />
      ) : (
        <p className="gunluk-muted">Bu mağaza pasif olduğu için kasa eklenemez.</p>
      )}
    </section>
  );
}
