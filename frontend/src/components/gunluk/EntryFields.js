import React from 'react';
import { idText } from '../../hooks/useRegisterEntry';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { itemName } from '../../utils/ledgerItems';
import { allRegisters, isClosedOn, writableRegisters } from '../../utils/ledgerRegisters';
import ChoiceField from './ChoiceField';
import LedgerField from './LedgerField';

/**
 * Hareket pencerelerinin ortak alanları. AmountField ve DescriptionField useEntryWindow sonucuyla da
 * çalışır, ötekiler useRegisterEntry sonucunu ister.
 */

const inputProps = ({ form, change, problems, tried, locked }, field) => ({
  value: form[field],
  onChange: change(field),
  disabled: locked,
  problem: problems[field],
  showProblem: tried,
});

export function AmountField({ entryWindow }) {
  return (
    <LedgerField
      {...inputProps(entryWindow, 'amount')}
      label="Tutar (₺)"
      inputMode="decimal"
      placeholder="0,00"
      autoComplete="off"
      className="gunluk-big gunluk-num"
    />
  );
}

export function DescriptionField({ entryWindow, label = 'Açıklama (isteğe bağlı)' }) {
  return (
    <LedgerField
      {...inputProps(entryWindow, 'description')}
      label={label}
      maxLength={300}
      autoComplete="off"
    />
  );
}

const REGISTER_NAMES = { registerId: 'registerName', counterRegisterId: 'counterRegisterName' };

/**
 * Kasa seçimi: o güne kayıt girilebilen kasalar. Seçili kasa ile kaydın kendi kasası, artık
 * seçilemese de listede kalır; yoksa ekranda başka kasa görünürdü. Günü kapanmış kasa işaretli
 * durur ama seçilemez. exclude, sunulmayacak kasadır.
 */
export function RegisterField({ entryWindow, field = 'registerId', label, branchId, exclude }) {
  const { me, setup } = useLedgerSetup();
  const { current, form, closedDay } = entryWindow;
  const own = idText(current?.[field]);
  const writable = writableRegisters({
    me,
    setup,
    date: form.date,
    branchId: current ? undefined : branchId,
  }).map(({ id }) => id);
  const all = allRegisters({ me, setup });
  const registers = all.filter(
    ({ id }) => String(id) !== exclude && (writable.includes(id) || [form[field], own].includes(String(id)))
  );
  // Aktarımın görülmeyen mağazadaki tarafı tanımlarda yoktur, adı kayıttan okunur.
  const hidden = own && !all.some(({ id }) => String(id) === own);
  return (
    <LedgerField {...inputProps(entryWindow, field)} label={label} as="select">
      {!form[field] && <option value="">Kasa seçin</option>}
      {registers.map(({ id, label: name }) => {
        const closed = isClosedOn(closedDay, form.date, id);
        return (
          <option key={id} value={id} disabled={closed}>
            {closed ? `${name} (gün kapalı)` : name}
          </option>
        );
      })}
      {hidden && <option value={own}>{current[REGISTER_NAMES[field]]}</option>}
    </LedgerField>
  );
}

/** Her zaman görünür; yalnızca seçilen kasaların mağazasını yöneten değiştirir. */
export function DateField({ entryWindow }) {
  const { me, setup } = useLedgerSetup();
  const { form, locked } = entryWindow;
  const chosen = allRegisters({ me, setup }).filter(({ id }) =>
    [form.registerId, form.counterRegisterId].includes(String(id))
  );
  const manages = me.admin || (chosen.length > 0 && chosen.every(({ level }) => level === 'MANAGE'));
  return (
    <LedgerField
      {...inputProps(entryWindow, 'date')}
      label="Tarih"
      type="date"
      max={me.today}
      disabled={locked || !manages}
      hint={!locked && form.date < me.today ? 'Bugüne değil, seçilen geçmiş güne yazılır.' : undefined}
    />
  );
}

/** Banka ya da gider türü: etkin olanlar ile seçili ve kayıttaki pasifler. */
function ItemField({ entryWindow, field, items, ...rest }) {
  const { current, form, change, problems, tried, locked } = entryWindow;
  const kept = [form[field], idText(current?.[field])];
  return (
    <ChoiceField
      {...rest}
      options={items
        .filter(({ id, active }) => active || kept.includes(String(id)))
        .map((item) => ({ id: item.id, name: itemName(item) }))}
      value={form[field]}
      onChange={change(field)}
      disabled={locked}
      problem={problems[field]}
      showProblem={tried}
    />
  );
}

const emptyText = (admin, name) =>
  admin
    ? `Henüz ${name} yok. Önce “Mağazalar ve yetkiler” ekranından ekleyin.`
    : `Henüz ${name} yok. Yöneticinizden eklemesini isteyin.`;

export function BankField({ entryWindow, label }) {
  const { me, setup } = useLedgerSetup();
  return (
    <ItemField
      entryWindow={entryWindow}
      field="bankId"
      items={setup.banks}
      label={label}
      emptyText={emptyText(me.admin, 'banka')}
    />
  );
}

export function CategoryField({ entryWindow, label }) {
  const { me, setup } = useLedgerSetup();
  return (
    <ItemField
      entryWindow={entryWindow}
      field="categoryId"
      items={setup.categories}
      label={label}
      emptyText={emptyText(me.admin, 'gider türü')}
    />
  );
}
