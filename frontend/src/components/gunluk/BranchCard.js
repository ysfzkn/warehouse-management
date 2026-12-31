import React, { useId } from 'react';
import { formatIsoDateTr } from '../../utils/date';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { formatTRY } from '../../utils/money';
import NamedButton from './NamedButton';

const cashText = ({ id, openingDate }, { failed, balanceOf }) => {
  if (failed) return 'alınamadı';
  const balance = balanceOf(id);
  if (balance === undefined) return 'yükleniyor…';
  return balance === null ? `Açılış ${formatIsoDateTr(openingDate)}` : formatTRY(balance);
};

function RegisterCash({ register, cash }) {
  const known = !cash.failed && typeof cash.balanceOf(register.id) === 'number';
  return (
    <span>
      <span className="visually-hidden">Bugünkü nakit: </span>
      <span className={known ? 'gunluk-num gunluk-cash' : 'gunluk-muted'}>{cashText(register, cash)}</span>
    </span>
  );
}

/** Mağaza ve kasaları. onEdit ve onEditRegister verilmezse (yönetici değilse) yalnızca kasa eklenir.
 * onMoveRegister, taşınacak başka etkin mağaza varsa verilir. cash: useTodayCash sonucu. */
export default function BranchCard({ branch, cash, onEdit, onAddRegister, onEditRegister, onMoveRegister }) {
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
              <b className={register.active ? undefined : 'gunluk-muted'}>{itemName(register)}</b>
              {register.active && <RegisterCash register={register} cash={cash} />}
              {onMoveRegister && register.active && (
                <NamedButton action="Taşı" name={register.name} onClick={() => onMoveRegister(register)} />
              )}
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
