import React, { useRef } from 'react';
import EmptyState from '../../components/EmptyState';
import EntryTable from '../../components/gunluk/EntryTable';
import LedgerFilters from '../../components/gunluk/LedgerFilters';
import ReadResults from '../../components/gunluk/ReadResults';
import StoreSelect from '../../components/gunluk/StoreSelect';
import { useEntryChecks } from '../../hooks/useEntryChecks';
import { useEntryList } from '../../hooks/useEntryList';
import { useLedgerAddress } from '../../hooks/useLedgerAddress';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useRefocus } from '../../hooks/useRefocus';
import { isReversedRange } from '../../utils/date';
import { IN_TONE, OUT_TONE, outgoingTRY, SALE_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';

/** Bu seçimle ödeme aranınca liste hep boştur; sebebi boş listede de yazar. */
function StoreNote({ filters: { branchId, registerId } }) {
  if (!branchId && !registerId) return null;
  return (
    <p className="gunluk-muted">
      Banka ödemeleri mağazalara bölünmez; mağaza ya da kasa seçiliyken listede ve toplamlarda yer almaz.
    </p>
  );
}

/** Sunucunun, filtrenin tamamı için verdiği toplamlar; görünen sayfadan toplanmaz. */
function Totals({ count, totals, filters }) {
  const { includeCancelled } = filters;
  return (
    <>
      <ul className="gunluk-keys" aria-label="Filtrenin toplamı">
        <li>
          {count} hareket{includeCancelled && ' (iptaller dahil)'}
        </li>
        <li>
          Satış <b className={`gunluk-num ${SALE_TONE}`}>{formatTRY(totals.sales)}</b>
        </li>
        {totals.collections > 0 && (
          <li>
            Taksit tahsilatı <b className={`gunluk-num ${IN_TONE}`}>{formatTRY(totals.collections)}</b>
          </li>
        )}
        <li>
          Gider <b className={`gunluk-num ${OUT_TONE}`}>{outgoingTRY(totals.expenses)}</b>
          {totals.commission > 0 && (
            <span className="gunluk-muted"> ({formatTRY(totals.commission)} banka kesintisi dahil)</span>
          )}
        </li>
        <li>
          Bankadan yatan <b className={`gunluk-num ${IN_TONE}`}>{formatTRY(totals.settled)}</b>
        </li>
      </ul>
      {includeCancelled && <p className="gunluk-muted">İptal edilen hareketler toplamlara girmez.</p>}
      <StoreNote filters={filters} />
    </>
  );
}

function NoEntries({ filtered }) {
  return filtered ? (
    <EmptyState
      compact
      title="Bu filtrelere uyan hareket yok"
      description="Filtreleri değiştirin ya da temizleyin."
    />
  ) : (
    <EmptyState
      compact
      title="Henüz hareket yok"
      description="Satış ve giderler Bugün ekranından eklenir, eklenince burada görünür."
    />
  );
}

/** Tüm hareketler: bütün kayıtlar, süzgeçleri ve süzgecin tamamına ait toplamlar. */
export default function EntriesPage() {
  const { filters, change, paging } = useLedgerAddress();
  const reversed = isReversedRange(filters);
  const list = useEntryList(reversed ? null : filters, paging);
  const heading = useRef(null);
  const refocus = useRefocus(() => heading.current);
  const reload = async () => {
    await list.reload();
    refocus();
  };
  const { apply, check } = useEntryChecks({
    source: list.data,
    refreshing: list.refreshing,
    reload: list.reload,
  });
  const { openEntry, element: openWindow } = useLedgerWindow(reload);
  const branchId = filters.branchId ?? null;

  return (
    <>
      <div className="gunluk-bar">
        <h1 ref={heading} tabIndex={-1}>
          Tüm hareketler
        </h1>
        <div className="gunluk-bar gunluk-day-tools">
          <StoreSelect value={branchId} onChange={(id) => change({ ...filters, branchId: id })} />
        </div>
      </div>
      {/* Boş sonucu EmptyState kendisi duyurur. */}
      <p className="visually-hidden" role="status">
        {list.data?.totalElements > 0 && !list.stale && `${list.data.totalElements} hareket listelendi.`}
      </p>
      <LedgerFilters value={filters} onChange={change} />
      {!reversed && (
        <section className="gunluk-card" aria-label="Hareketler">
          <ReadResults read={list} problemTitle="Hareketler yüklenemedi">
            {({ content, totalElements, metadata }) =>
              totalElements > 0 ? (
                <>
                  <Totals count={totalElements} totals={metadata.totals} filters={filters} />
                  <EntryTable
                    entries={content.map(apply)}
                    branchId={branchId}
                    onOpen={openEntry}
                    onCheck={(entry, checked) => check([entry], checked)}
                  />
                </>
              ) : (
                <>
                  <NoEntries filtered={Object.keys(filters).length > 0} />
                  <StoreNote filters={filters} />
                </>
              )
            }
          </ReadResults>
        </section>
      )}
      {openWindow}
    </>
  );
}
