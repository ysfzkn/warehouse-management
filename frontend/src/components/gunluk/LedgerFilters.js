import React, { useId, useRef, useState } from 'react';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useSearchText } from '../../hooks/useSearchText';
import { ledgerApi } from '../../utils/ledgerApi';
import { TYPE_NAMES } from '../../utils/ledgerEntryTexts';
import { SEARCH_LIMIT, typesFor } from '../../utils/ledgerFilters';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { SALE_METHODS } from '../../utils/ledgerMethods';
import { allRegisters } from '../../utils/ledgerRegisters';
import DateRange from './DateRange';
import LedgerField from './LedgerField';
import PeriodChips from './PeriodChips';

/** "Diğer filtreler" düğmesinin ardında duranlar. */
const BEHIND_BUTTON = ['registerId', 'method', 'bankId', 'categoryId', 'createdBy', 'includeCancelled'];

/** Boş bırakılan uç süzgeçten kalkar. */
export const withDates = ({ from: _from, to: _to, ...rest }, from, to) => ({
  ...(from && { from }),
  ...(to && { to }),
  ...rest,
});

const askCreators = () => ledgerApi.creators();
const itemOptions = (items) => activeFirst(items).map((item) => [item.id, itemName(item)]);

/** Boş seçeneği "hepsi" olan süzgeç kutusu. */
export function Choice({ label, all, options, value, onChange }) {
  return (
    <LedgerField label={label} as="select" value={value ?? ''} onChange={onChange}>
      <option value="">{all}</option>
      {options.map(([id, name]) => (
        <option key={id} value={id}>
          {name}
        </option>
      ))}
    </LedgerField>
  );
}

function Check({ label, checked, onChange }) {
  return (
    <label className="gunluk-check">
      <input
        type="checkbox"
        className="form-check-input"
        checked={!!checked}
        onChange={(event) => onChange(event.target.checked)}
      />
      {label}
    </label>
  );
}

/**
 * Tüm hareketlerin süzgeçleri. value yalnızca etkin süzgeçleri taşır (utils/ledgerFilters); mağaza
 * sayfanın başlığında seçilir ama kasaları daraltır ve "Temizle" ile o da kalkar.
 * onChange(yeni value, seçenekler): arama, geçmişe adım eklenmesin diye { replace: true } ile gelir.
 */
export default function LedgerFilters({ value, onChange }) {
  const { me, setup } = useLedgerSetup();
  const { data: creators, error: creatorsProblem, reload: reloadCreators } = useLedgerRead(askCreators);
  const restId = useId();
  const [open, setOpen] = useState(false);
  const [cleared, setCleared] = useState(0);
  const box = useRef(null);

  const set = (name, picked, options) => {
    const { [name]: _, ...rest } = value;
    onChange(picked ? { ...rest, [name]: picked } : rest, options);
  };
  const [text, setText] = useSearchText(value.q ?? '', (q) => set('q', q, { replace: true }));
  const clear = () => {
    setText('');
    setCleared((count) => count + 1);
    onChange({});
    // Basılan düğme kapanır. Yazı alanı odaklansaydı telefonda klavye açılırdı.
    box.current.focus({ preventScroll: true });
  };

  const registers = allRegisters({ me, setup }).filter(
    ({ branchId }) => !value.branchId || branchId === value.branchId
  );
  // Adresten gelen ad listede olmasa da seçili görünür; yoksa sonuçların neden az olduğu anlaşılmaz.
  const people = [...new Set([...(creators ?? []), value.createdBy])].filter(Boolean);
  const behind = BEHIND_BUTTON.filter((name) => value[name]).length;
  const pickId = (name) => (id) => set(name, Number(id));

  return (
    <section className="gunluk-card" aria-label="Filtreler" ref={box} tabIndex={-1}>
      <PeriodChips
        names={['today', 'week', 'month', 'lastMonth']}
        today={me.today}
        range={value}
        clearable
        onPick={({ from, to }) => {
          setCleared((count) => count + 1); // Yazılmakta olan tarih seçilen dönemin üstüne gelmesin.
          onChange(withDates(value, from, to));
        }}
      />
      <div className="gunluk-filters">
        <LedgerField
          label="Ara"
          type="search"
          placeholder="Müşteri, açıklama ya da kişi"
          maxLength={SEARCH_LIMIT}
          autoComplete="off"
          value={text}
          onChange={setText}
        />
        <Choice
          label="Tür"
          all="Tüm türler"
          options={typesFor(me).map((type) => [type, TYPE_NAMES[type]])}
          value={value.type}
          onChange={(type) => set('type', type)}
        />
        <DateRange
          key={cleared}
          max={me.today}
          range={{ from: value.from ?? '', to: value.to ?? '' }}
          onRange={({ from, to }) => onChange(withDates(value, from, to))}
        />
        <Check
          label="Yalnızca kontrol edilmemişler"
          checked={value.unchecked}
          onChange={(checked) => set('unchecked', checked)}
        />
        <button
          type="button"
          className="btn btn-outline-secondary gunluk-more-toggle"
          aria-expanded={open}
          aria-controls={restId}
          onClick={() => setOpen(!open)}
        >
          Diğer filtreler{behind > 0 && ` · ${behind} etkin`}
        </button>
        <div
          id={restId}
          className={`gunluk-more${open ? ' gunluk-more-open' : ''}`}
          data-testid="more-filters"
        >
          <Choice
            label="Kasa"
            all="Tüm kasalar"
            options={activeFirst(registers).map(({ id, label }) => [id, label])}
            value={value.registerId}
            onChange={pickId('registerId')}
          />
          <Choice
            label="Ödeme şekli"
            all="Tüm ödemeler"
            options={Object.entries({ ...SALE_METHODS, TRANSFER: 'Havale, bankadan ödenen' })}
            value={value.method}
            onChange={(method) => set('method', method)}
          />
          <Choice
            label="Banka"
            all="Tüm bankalar"
            options={itemOptions(setup.banks)}
            value={value.bankId}
            onChange={pickId('bankId')}
          />
          <Choice
            label="Gider türü"
            all="Tüm gider türleri"
            options={itemOptions(setup.categories)}
            value={value.categoryId}
            onChange={pickId('categoryId')}
          />
          <Choice
            label="Giren kişi"
            all="Herkes"
            options={people.map((name) => [name, name])}
            value={value.createdBy}
            onChange={(name) => set('createdBy', name)}
          />
          <Check
            label="Silinenleri göster"
            checked={value.includeCancelled}
            onChange={(checked) => set('includeCancelled', checked)}
          />
          {creatorsProblem && (
            <p className="gunluk-muted gunluk-line" role="status">
              Kişi listesi yüklenemedi, öteki filtreler çalışır.{' '}
              <button type="button" className="btn btn-link gunluk-cell-btn" onClick={reloadCreators}>
                Yeniden dene
              </button>
            </p>
          )}
        </div>
      </div>
      <button
        type="button"
        className="btn btn-link gunluk-row-btn gunluk-clear"
        disabled={!Object.keys(value).length && !text}
        onClick={clear}
      >
        Temizle
      </button>
    </section>
  );
}
