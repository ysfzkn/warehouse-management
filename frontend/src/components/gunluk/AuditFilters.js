import React, { useRef, useState } from 'react';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useSearchText } from '../../hooks/useSearchText';
import { ledgerApi } from '../../utils/ledgerApi';
import { TYPE_NAMES } from '../../utils/ledgerEntryTexts';
import { AUDIT_ACTIONS, auditTypesFor, SEARCH_LIMIT } from '../../utils/ledgerFilters';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { managedBranches } from '../../utils/ledgerRegisters';
import DateRange from './DateRange';
import LedgerField from './LedgerField';
import { Choice, withDates } from './LedgerFilters';
import PeriodChips from './PeriodChips';

const askPeople = () => ledgerApi.auditPeople();

/**
 * İşlem kayıtlarının süzgeçleri. value yalnızca etkin süzgeçleri taşır (readAuditFilters).
 * onChange(yeni value, seçenekler): arama, geçmişe adım eklenmesin diye { replace: true } ile gelir.
 */
export default function AuditFilters({ value, onChange }) {
  const { me, setup } = useLedgerSetup();
  const { data: names, error: namesProblem, reload: reloadNames } = useLedgerRead(askPeople);
  const [cleared, setCleared] = useState(0);
  const box = useRef(null);
  const branches = managedBranches({ me, setup });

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
  // Adresten gelen ad listede olmasa da seçili görünür; yoksa sonuçların neden az olduğu anlaşılmaz.
  const people = [...new Set([...(names ?? []), value.changedBy])].filter(Boolean);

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
          placeholder="Müşteri, açıklama ya da sebep"
          maxLength={SEARCH_LIMIT}
          autoComplete="off"
          value={text}
          onChange={setText}
        />
        <Choice
          label="Kim yaptı"
          all="Herkes"
          options={people.map((name) => [name, name])}
          value={value.changedBy}
          onChange={(name) => set('changedBy', name)}
        />
        <Choice
          label="Ne yaptı"
          all="Tüm işlemler"
          options={Object.entries(AUDIT_ACTIONS)}
          value={value.action}
          onChange={(action) => set('action', action)}
        />
        <Choice
          label="Kayıt türü"
          all="Tüm türler"
          options={auditTypesFor(me).map((type) => [type, TYPE_NAMES[type]])}
          value={value.type}
          onChange={(type) => set('type', type)}
        />
        <DateRange
          key={cleared}
          max={me.today}
          range={{ from: value.from ?? '', to: value.to ?? '' }}
          onRange={({ from, to }) => onChange(withDates(value, from, to))}
        />
        {branches.length > 1 && (
          <Choice
            label="Mağaza"
            all="Tüm mağazalar"
            options={activeFirst(branches).map((branch) => [branch.id, itemName(branch)])}
            value={value.branchId}
            onChange={(id) => set('branchId', Number(id))}
          />
        )}
        {namesProblem && (
          <p className="gunluk-muted gunluk-line" role="status">
            Kişi listesi yüklenemedi, öteki filtreler çalışır.{' '}
            <button type="button" className="btn btn-link gunluk-cell-btn" onClick={reloadNames}>
              Yeniden dene
            </button>
          </p>
        )}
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
