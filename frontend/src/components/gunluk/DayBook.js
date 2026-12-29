import React, { useId, useState } from 'react';
import { formatTRY } from '../../utils/money';
import EntryRow from './EntryRow';
import OpenButton from './OpenButton';
import PaymentSplitBar from './PaymentSplitBar';
import RegisterPanel from './RegisterPanel';

/** Kalabalık günde kasalar ve bankaya yatanlar sayfanın dibinde kalmasın diye liste kısa başlar. */
const SHORT_LIST = 8;
const FOLD_FROM = SHORT_LIST + 3;

const BANK_TYPES = ['BANK_SETTLEMENT', 'BANK_DEPOSIT'];

function EntryRows({ entries, onOpen, opening, branchId, children }) {
  return (
    <ul className="gunluk-rows">
      {entries.map((entry) => (
        <li key={entry.id}>
          <EntryRow entry={entry} onOpen={onOpen} disabled={!!opening} branchId={branchId} />
        </li>
      ))}
      {children}
    </ul>
  );
}

function Summary({ totals }) {
  return (
    <section className="gunluk-card gunluk-sum" aria-label="Günün özeti">
      <div>
        <span className="gunluk-muted">Satış</span>
        <strong className="gunluk-num gunluk-in">{formatTRY(totals.sales)}</strong>
      </div>
      <div>
        <span className="gunluk-muted">Gider</span>
        <strong className="gunluk-num gunluk-out">{formatTRY(totals.expenses)}</strong>
      </div>
      <div>
        <span className="gunluk-muted">Günün farkı</span>
        <strong className="gunluk-num">{formatTRY(totals.net)}</strong>
      </div>
      <div className="gunluk-where">
        <b>Satış nasıl ödendi</b>
        <PaymentSplitBar totals={totals} />
      </div>
    </section>
  );
}

function Column({ title, entries, total, tone, emptyText, onOpen, opening, branchId, extraRow, note }) {
  const titleId = useId();
  const listId = useId();
  const [open, setOpen] = useState(false);
  const foldable = entries.length >= FOLD_FROM;
  const shown = foldable && !open ? entries.slice(0, SHORT_LIST) : entries;
  return (
    <section aria-labelledby={titleId}>
      <div className="gunluk-column-head">
        <h2 id={titleId}>{title}</h2>
        <span className="gunluk-tag">{entries.length} kayıt</span>
        <span className={`gunluk-num ${tone}`}>{formatTRY(total)}</span>
      </div>
      {entries.length > 0 || extraRow ? (
        <div id={listId}>
          <EntryRows entries={shown} onOpen={onOpen} opening={opening} branchId={branchId}>
            {extraRow}
          </EntryRows>
        </div>
      ) : (
        <p className="gunluk-empty">{emptyText}</p>
      )}
      {foldable && (
        <button
          type="button"
          className="btn btn-link gunluk-fold"
          aria-expanded={open}
          aria-controls={listId}
          onClick={() => setOpen(!open)}
        >
          {open ? 'Daha az göster' : `${entries.length} kaydın tümünü göster`}
        </button>
      )}
      {note && <p className="gunluk-muted gunluk-column-note">{note}</p>}
    </section>
  );
}

function Card({ title, note, children }) {
  const titleId = useId();
  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <h2 id={titleId}>{title}</h2>
      <p className="gunluk-muted">{note}</p>
      {children}
    </section>
  );
}

/**
 * Bir günün defteri. day: DayViewDto. branchId: seçili tek mağaza, yoksa null; seçiliyse sunucu banka
 * ödemesini ve kesintisini vermez, ekran bunu söyler. canAdd: güne kayıt girilebilen açık kasa var.
 * onOpen(entry) kaydı, onOpenNew(type) kasası seçilmemiş yeni kaydı açar; opening beklenen
 * düğmedir (useNewEntryWindow). Kasa satırlarının işlemleri registerPanel'dedir.
 */
export default function DayBook({ day, branchId, canAdd, opening, onOpen, onOpenNew, registerPanel }) {
  const { totals, income, expenses, transfers } = day;
  const toBank = transfers.filter(({ type }) => BANK_TYPES.includes(type));
  const inCash = transfers.filter(({ type }) => !BANK_TYPES.includes(type));
  return (
    <>
      <Summary totals={totals} />
      <div className="gunluk-card gunluk-book">
        <Column
          title="Gelir"
          entries={income}
          total={totals.sales}
          tone="gunluk-in"
          emptyText={`Bu gün için satış girilmemiş.${canAdd ? ' “Satış ekle” ile başlayın.' : ''}`}
          onOpen={onOpen}
          opening={opening}
          branchId={branchId}
        />
        <Column
          title="Gider"
          entries={expenses}
          total={totals.expenses}
          tone="gunluk-out"
          emptyText="Bu gün için gider girilmemiş."
          onOpen={onOpen}
          opening={opening}
          branchId={branchId}
          extraRow={
            totals.commission > 0 && (
              <li className="gunluk-row">
                <span />
                <span>
                  <b>Banka kesintisi</b>{' '}
                  <span className="gunluk-muted">Kart ödemelerinden bankanın kestiği</span>
                </span>{' '}
                <b className="gunluk-num">{formatTRY(totals.commission)}</b>
              </li>
            )
          }
          note={
            !!branchId &&
            'Banka kesintisi mağazalara bölünmez, yalnızca “Tüm mağazalar” görünümünde yer alır.'
          }
        />
      </div>
      <div className="gunluk-two">
        <Card title="Kasalar" note="Gün sonunda kasada olması gereken nakit">
          <RegisterPanel registers={day.registers} opening={opening} {...registerPanel} />
        </Card>
        <div className="gunluk-stack">
          <Card title="Bankaya yatanlar" note="Satış toplamına eklenmez, para yer değiştirir">
            {toBank.length > 0 ? (
              <EntryRows entries={toBank} onOpen={onOpen} opening={opening} branchId={branchId} />
            ) : (
              <p className="gunluk-empty">Bu gün bankaya yatan yok.</p>
            )}
            {!!branchId && (
              <p className="gunluk-muted">Bankaların ödemeleri “Tüm mağazalar” görünümündedir.</p>
            )}
            {canAdd && (
              <OpenButton
                type="BANK_DEPOSIT"
                className="btn-outline-secondary gunluk-row-btn"
                opening={opening}
                onOpen={onOpenNew}
              >
                Kasadan bankaya yatır
              </OpenButton>
            )}
          </Card>
          {inCash.length > 0 && (
            <Card title="Kasa hareketleri" note="Satış ya da gider sayılmaz">
              <EntryRows entries={inCash} onOpen={onOpen} opening={opening} branchId={branchId} />
            </Card>
          )}
        </div>
      </div>
    </>
  );
}
