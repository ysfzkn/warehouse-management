import React, { useId, useState } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr, isReversedRange } from '../../utils/date';
import { entryTexts } from '../../utils/ledgerEntryTexts';
import { registerNames, storeToName } from '../../utils/ledgerRegisters';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { IN_TONE, OUT_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import DateRange from './DateRange';
import PeriodChips from './PeriodChips';
import ReadResults from './ReadResults';

/** Hesaba giren artıyla, çıkan eksiyle yazılır; sıfırın işareti yoktur. */
const signed = (amount) => `${amount > 0 ? '+' : ''}${formatTRY(amount)}`;

function Totals({ totals }) {
  return (
    <ul className="gunluk-keys" aria-label="Dönemin toplamı">
      <li>
        Giren <b className={`gunluk-num ${IN_TONE}`}>{signed(totals.in)}</b>
      </li>
      <li>
        Çıkan{' '}
        <b className={`gunluk-num ${OUT_TONE}`}>{totals.out > 0 ? signed(-totals.out) : formatTRY(0)}</b>
      </li>
      <li>
        Fark <b className="gunluk-num">{signed(sumAmounts([totals.in, -totals.out]))}</b>
      </li>
    </ul>
  );
}

function MovementRow({ entry, direction, disabled, onOpen }) {
  const { me, setup } = useLedgerSetup();
  const incoming = direction === 'IN';
  const [title, detail] = entryTexts(entry, {
    ...registerNames(entry, { setup, branchId: null }),
    store: storeToName({ setup, branchId: null, registerId: entry.registerId, storeId: entry.branchId }),
  });
  return (
    <button
      type="button"
      className="gunluk-row gunluk-row-day"
      disabled={disabled}
      onClick={() => onOpen(entry)}
    >
      <span className="gunluk-muted gunluk-num">{formatShortDayTr(entry.date, me.today)}</span>{' '}
      <span>
        <b>{title}</b> <span className="gunluk-muted">{detail}</span>
      </span>{' '}
      <b className={`gunluk-num ${incoming ? IN_TONE : OUT_TONE}`}>
        <span className="visually-hidden">{incoming ? 'Giren' : 'Çıkan'} </span>
        {signed(incoming ? entry.amount : -entry.amount)}
      </b>
    </button>
  );
}

/**
 * Seçili bankanın hesabına giren ve çıkan para. list: useBankMovements sonucu; range ters ise
 * istenmemiş olmalıdır. onRange(null) varsayılan döneme (bu ay) döner.
 */
export default function BankMovements({ bankName, range, onRange, list, onOpen, disabled, titleRef }) {
  const { me } = useLedgerSetup();
  const titleId = useId();
  const [resets, setResets] = useState(0);
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <div className="gunluk-bar gunluk-range">
        <h2 ref={titleRef} id={titleId} className="gunluk-grow" tabIndex={-1}>
          {bankName}, hesap hareketleri
        </h2>
        <DateRange key={resets} range={range} onRange={onRange} max={me.today} required />
      </div>
      <PeriodChips
        names={['today', 'week', 'month', 'lastMonth']}
        today={me.today}
        range={range}
        onPick={(period) => {
          setResets((count) => count + 1); // Yazılmakta olan tarih seçilen dönemin üstüne gelmesin.
          onRange(period);
        }}
      />
      {!isReversedRange(range) && (
        <ReadResults read={list} problemTitle="Hesap hareketleri yüklenemedi">
          {({ content, metadata }) =>
            content.length > 0 ? (
              <>
                <Totals totals={metadata.totals} />
                <ul className="gunluk-rows gunluk-rows-flush">
                  {content.map(({ entry, direction }) => (
                    <li key={entry.id}>
                      <MovementRow entry={entry} direction={direction} disabled={disabled} onOpen={onOpen} />
                    </li>
                  ))}
                </ul>
              </>
            ) : (
              <p className="gunluk-empty">
                {me.admin
                  ? 'Bu tarihlerde bu hesapta hareket yok.'
                  : 'Bu tarihlerde bu hesapta görebildiğiniz bir hareket yok.'}
              </p>
            )
          }
        </ReadResults>
      )}
      <p className="gunluk-muted">
        {!me.admin && 'Yalnızca gördüğünüz mağazaların hareketleri toplanır. '}
        Kartla ödenen gider burada yer almaz; kart borcu ödenince “Ödeme yap” ile girilir.
      </p>
    </section>
  );
}
