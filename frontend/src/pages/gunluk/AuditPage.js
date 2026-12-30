import React, { useRef } from 'react';
import EmptyState from '../../components/EmptyState';
import AuditFilters from '../../components/gunluk/AuditFilters';
import AuditList from '../../components/gunluk/AuditList';
import ReadResults from '../../components/gunluk/ReadResults';
import { useEntryList } from '../../hooks/useEntryList';
import { useLedgerAddress } from '../../hooks/useLedgerAddress';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useRefocus } from '../../hooks/useRefocus';
import { isReversedRange } from '../../utils/date';
import { ledgerApi } from '../../utils/ledgerApi';
import { readAuditFilters } from '../../utils/ledgerFilters';
import './gunluk-kayitlar.css';

const askAudit = (query) => ledgerApi.audit(query);

/** İşlem kayıtları: kim, ne zaman, neyi ekledi, düzeltti, sildi; hangi günü kapattı ve açtı. */
export default function AuditPage() {
  const { filters, change, paging } = useLedgerAddress(readAuditFilters);
  const reversed = isReversedRange(filters);
  const list = useEntryList(reversed ? null : filters, paging, askAudit);
  const heading = useRef(null);
  const refocus = useRefocus(() => heading.current);
  const reload = async () => {
    await list.reload();
    refocus();
  };
  const { openEntry, element: openWindow } = useLedgerWindow(reload);
  const count = list.data?.totalElements;

  return (
    <>
      <div className="gunluk-bar">
        <h1 ref={heading} tabIndex={-1}>
          İşlem kayıtları
        </h1>
      </div>
      <p className="gunluk-muted">
        Kim, ne zaman, neyi ekledi, düzeltti ya da sildi. Tarihler işlemin yapıldığı gündür. Bu kayıtlar
        değiştirilemez ve silinemez.
      </p>
      {/* Boş sonucu EmptyState kendisi duyurur. */}
      <p className="visually-hidden" role="status">
        {count > 0 && !list.stale && `${count} işlem listelendi.`}
      </p>
      <AuditFilters value={filters} onChange={change} />
      {!reversed && (
        <section className="gunluk-card" aria-label="İşlemler">
          <ReadResults read={list} problemTitle="İşlem kayıtları yüklenemedi">
            {({ content, totalElements }) =>
              totalElements > 0 ? (
                <>
                  <p className="gunluk-muted">{totalElements} işlem</p>
                  <AuditList rows={content} onOpen={openEntry} />
                </>
              ) : (
                <EmptyState
                  compact
                  title={Object.keys(filters).length ? 'Bu filtrelere uyan işlem yok' : 'Henüz işlem yok'}
                  description={
                    Object.keys(filters).length
                      ? 'Filtreleri değiştirin ya da temizleyin.'
                      : 'Günlük’e girilen her kayıt ve değişiklik burada görünür.'
                  }
                />
              )
            }
          </ReadResults>
        </section>
      )}
      {openWindow}
    </>
  );
}
