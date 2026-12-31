import React from 'react';
import { idText } from '../../hooks/useRegisterEntry';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { itemName } from '../../utils/ledgerItems';
import { allRegisters, writableRegisters, writableStores } from '../../utils/ledgerRegisters';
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
  const { current, form, isClosed } = entryWindow;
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
        const closed = isClosed(form.date, id);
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

/**
 * Kasasız kaydın mağazası. Kişi tek mağaza görüyorsa sorulmaz. Seçim kasayı da o mağazaya taşır ki
 * ödeme nakde çevrilince başka mağazanın kasası seçili kalmasın.
 */
function StoreField({ entryWindow, branchId }) {
  const { me, setup } = useLedgerSetup();
  const { current, form, change } = entryWindow;
  if (setup.branches.length < 2) return null;
  const kept = [form.storeId, idText(current?.branchId)];
  const writable = writableStores({
    me,
    setup,
    date: form.date,
    branchId: current ? undefined : branchId,
  }).map(({ id }) => id);
  const pick = (storeId) => {
    change('storeId')(storeId);
    const own = writableRegisters({ me, setup, date: form.date, branchId: Number(storeId) });
    if (own.some(({ id }) => String(id) === form.registerId)) return;
    change('registerId')(own.length === 1 ? String(own[0].id) : '');
  };
  return (
    <LedgerField {...inputProps(entryWindow, 'storeId')} onChange={pick} label="Mağaza" as="select">
      {!form.storeId && <option value="">Mağaza seçin</option>}
      {setup.branches
        .filter(({ id }) => writable.includes(id) || kept.includes(String(id)))
        .map((branch) => (
          <option key={branch.id} value={branch.id}>
            {itemName(branch)}
          </option>
        ))}
    </LedgerField>
  );
}

/** Kaydın yeri: nakitse mağaza ve kasa, para bankadan geçiyorsa yalnızca mağaza. */
export function PlaceField({ entryWindow, branchId, registerLabel = 'Mağaza ve kasa' }) {
  const data = useLedgerSetup();
  if (!entryWindow.withRegister) return <StoreField entryWindow={entryWindow} branchId={branchId} />;
  const pick = (field) => (registerId) => {
    entryWindow.change(field)(registerId);
    const register = allRegisters(data).find(({ id }) => String(id) === registerId);
    if (register) entryWindow.change('storeId')(String(register.branchId));
  };
  return (
    <RegisterField entryWindow={{ ...entryWindow, change: pick }} label={registerLabel} branchId={branchId} />
  );
}

/** Her zaman görünür; yalnızca seçilen kasaların mağazasını yöneten değiştirir. */
export function DateField({ entryWindow }) {
  const { me } = useLedgerSetup();
  const { form, locked, manages } = entryWindow;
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
