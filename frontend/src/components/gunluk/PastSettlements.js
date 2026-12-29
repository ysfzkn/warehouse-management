import React, { useId } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { isReversedRange } from '../../utils/date';
import ErrorState from '../ErrorState';
import PaginationControls from '../PaginationControls';
import DateRange from './DateRange';
import LedgerLoading from './LedgerLoading';
import RefreshProblem from './RefreshProblem';
import SettlementTable from './SettlementTable';

function Results({ list, onOpen, disabled }) {
  const { me } = useLedgerSetup();
  const { data, stale, refreshing, error, reload, page, setPage } = list;
  if (error && (!data || stale)) {
    return <ErrorState compact title="Ödemeler yüklenemedi" description={error} onRetry={reload} />;
  }
  if (!data) return <LedgerLoading />;
  return (
    <div className="gunluk-day" aria-busy={refreshing}>
      <p className="gunluk-refreshing" role="status">
        {stale && <span className="gunluk-tag">Yenileniyor…</span>}
      </p>
      {error && <RefreshProblem error={error} onRetry={reload} />}
      <div className={stale ? 'gunluk-stale' : undefined} inert={stale ? '' : undefined}>
        {data.content.length > 0 ? (
          <SettlementTable settlements={data.content} onOpen={onOpen} disabled={disabled} />
        ) : (
          <p className="gunluk-empty">
            {me.admin
              ? 'Bu tarihlerde bu bankadan işlenmiş ödeme yok.'
              : 'Bu tarihlerde görebildiğiniz bir ödeme yok. İçinde görmediğiniz mağazaların satışı olan ' +
                'ödemeler burada listelenmez.'}
          </p>
        )}
      </div>
      <PaginationControls
        className="gunluk-pages"
        page={page}
        totalPages={data.totalPages}
        onPageChange={setPage}
      />
    </div>
  );
}

/**
 * Bankanın yatan toplu ödemeleri, tarih süzgeci ve sayfalama. list: useEntryList sonucu.
 * range: { from, to }; ters aralık için list istenmemiş olmalıdır.
 */
export default function PastSettlements({ bankName, range, onRange, list, onOpen, disabled }) {
  const { me } = useLedgerSetup();
  const titleId = useId();
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <div className="gunluk-bar gunluk-range">
        <h2 id={titleId} className="gunluk-grow">
          {bankName}, yatan toplu ödemeler
        </h2>
        <DateRange range={range} onRange={onRange} max={me.today} />
      </div>
      {!isReversedRange(range) && <Results list={list} onOpen={onOpen} disabled={disabled} />}
    </section>
  );
}
