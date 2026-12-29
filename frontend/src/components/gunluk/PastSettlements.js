import React, { useId } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { isReversedRange } from '../../utils/date';
import DateRange from './DateRange';
import ReadResults from './ReadResults';
import SettlementTable from './SettlementTable';

function Results({ list, onOpen, disabled }) {
  const { me } = useLedgerSetup();
  return (
    <ReadResults read={list} problemTitle="Ödemeler yüklenemedi">
      {({ content }) =>
        content.length > 0 ? (
          <SettlementTable settlements={content} onOpen={onOpen} disabled={disabled} />
        ) : (
          <p className="gunluk-empty">
            {me.admin
              ? 'Bu tarihlerde bu bankadan işlenmiş ödeme yok.'
              : 'Bu tarihlerde görebildiğiniz bir ödeme yok. İçinde görmediğiniz mağazaların satışı olan ' +
                'ödemeler burada listelenmez.'}
          </p>
        )
      }
    </ReadResults>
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
