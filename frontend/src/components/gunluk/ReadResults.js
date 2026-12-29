import React, { useRef } from 'react';
import ErrorState from '../ErrorState';
import PaginationControls from '../PaginationControls';
import LedgerLoading from './LedgerLoading';
import RefreshProblem from './RefreshProblem';

/**
 * Okunan bir listenin hâlleri: yükleniyor, yüklenemedi, yenileniyor ve dolu. read: useLedgerRead ya
 * da useEntryList sonucu; ikincisinde sayfalar da çizilir. children(data) içeriği çizer, boş
 * metin de onundur. Sayfa değişince listenin bölümü baştan görünür. Başka süzgecin eski sonucu yenisi gelene kadar soluk durur ve basılamaz.
 */
export default function ReadResults({ read, problemTitle, children }) {
  const { data, stale, refreshing, error, reload, page, setPage } = read;
  const box = useRef(null);
  const turnTo = (target) => {
    setPage(target);
    box.current.closest('section')?.scrollIntoView();
  };
  if (error && (!data || stale)) {
    return <ErrorState compact title={problemTitle} description={error} onRetry={reload} />;
  }
  if (!data) return <LedgerLoading />;
  return (
    <div className="gunluk-day" ref={box} aria-busy={refreshing}>
      <p className="gunluk-refreshing" role="status">
        {stale && <span className="gunluk-tag">Yenileniyor…</span>}
      </p>
      {error && <RefreshProblem error={error} onRetry={reload} />}
      <div className={stale ? 'gunluk-stale' : undefined} inert={stale ? '' : undefined}>
        {children(data)}
      </div>
      {setPage && (
        <PaginationControls
          className="gunluk-pages"
          page={page}
          totalPages={data.totalPages}
          onPageChange={turnTo}
        />
      )}
    </div>
  );
}
