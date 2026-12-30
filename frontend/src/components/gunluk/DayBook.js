import React, { useId, useState } from 'react';
import { METHODS } from '../../utils/ledgerMethods';
import { IN_TONE, OUT_TONE, outgoingTRY, SALE_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import { hasMark } from './CheckMark';
import CheckProgress from './CheckProgress';
import EntryRow from './EntryRow';
import OpenButton from './OpenButton';
import PaymentSplitBar from './PaymentSplitBar';
import RegisterPanel from './RegisterPanel';

/** Kalabalık günde kasalar ve bankaya yatanlar sayfanın dibinde kalmasın diye liste kısa başlar. */
const SHORT_LIST = 8;
const FOLD_FROM = SHORT_LIST + 3;

const TO_BANK_TYPES = ['BANK_SETTLEMENT', 'BANK_DEPOSIT'];
const ACCOUNT_TYPES = ['BANK_IN', 'BANK_OUT', 'BANK_TRANSFER'];

/** rowProps: bütün listelerin satırlarına aynı geçen { onOpen, onCheck, opening, branchId }.
 * Günde kutusu ya da işareti olan kayıt yoksa onCheck verilmez, satırlar boş kutu yeri ayırmaz. */
function EntryRows({ entries, rowProps: { onOpen, onCheck, opening, branchId }, children }) {
  return (
    <ul className="gunluk-rows">
      {entries.map((entry) => (
        <li key={entry.id}>
          <EntryRow
            entry={entry}
            onOpen={onOpen}
            onCheck={onCheck}
            disabled={!!opening}
            branchId={branchId}
          />
        </li>
      ))}
      {children}
    </ul>
  );
}

function Figure({ label, note, tone = '', children }) {
  return (
    <div>
      <span className="gunluk-muted">{label}</span>
      <strong className={`gunluk-num ${tone}`.trim()}>{children}</strong>
      {note && <span className="gunluk-muted gunluk-sum-note">{note}</span>}
    </div>
  );
}

function Summary({ totals }) {
  const { sales, collections = 0, expenses, net } = totals;
  return (
    <section className="gunluk-card gunluk-sum" aria-label="Günün özeti">
      <Figure label="Satış" tone={SALE_TONE}>
        {formatTRY(sales)}
      </Figure>
      <Figure label="Taksit tahsilatı" note="Satışa eklenmez" tone={IN_TONE}>
        {formatTRY(collections)}
      </Figure>
      <Figure label="Gider" tone={OUT_TONE}>
        {outgoingTRY(expenses)}
      </Figure>
      <Figure label="Günün farkı" note="Satış eksi gider">
        {formatTRY(net)}
      </Figure>
      <div className="gunluk-where">
        <b>Satış nasıl ödendi</b>
        <PaymentSplitBar totals={totals} />
      </div>
    </section>
  );
}

function Column({ title, entries, total, tone, emptyText, rowProps, extraRow, note }) {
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
        <span className={`gunluk-num ${tone}`}>{total}</span>
      </div>
      {entries.length > 0 || extraRow ? (
        <div id={listId}>
          <EntryRows entries={shown} rowProps={rowProps}>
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

const COLLECTED_BY = [
  ['CASH', 'cashCollections'],
  ['CARD', 'cardCollections'],
  ['TRANSFER', 'transferCollections'],
];

/** Günün taksit tahsilatları. Satışları satış gününde yazıldığı için toplama yeniden girmez. */
function Collections({ entries, totals, rowProps }) {
  const titleId = useId();
  const paid = COLLECTED_BY.filter(([, field]) => totals[field] > 0);
  return (
    <section className="gunluk-card gunluk-flush" aria-labelledby={titleId}>
      <div className="gunluk-column-head">
        <h2 id={titleId}>Taksit tahsilatı</h2>
        <span className="gunluk-tag">{entries.length} kayıt</span>
        <span className={`gunluk-num ${IN_TONE}`}>{formatTRY(totals.collections)}</span>
        <p className="gunluk-muted gunluk-line">
          Satış toplamına eklenmez, taksitli satışın tamamı satıldığı gün yazılır.
          {paid.length > 1 &&
            ` ${paid.map(([method, field]) => `${METHODS[method]} ${formatTRY(totals[field])}`).join(', ')}.`}
        </p>
      </div>
      <EntryRows entries={entries} rowProps={rowProps} />
    </section>
  );
}

/**
 * Bir günün defteri. day: DayViewDto. branchId: seçili tek mağaza, yoksa null; seçiliyse sunucu banka
 * ödemesini ve kesintisini vermez, ekran bunu söyler. canAdd: güne kayıt girilebilir.
 * canAddCash: günü kapanmamış, nakit yazılabilen kasa var.
 * onOpen(entry) kaydı, onOpenNew(type) kasası seçilmemiş yeni kaydı açar; opening beklenen
 * düğmedir (useNewEntryWindow). onCheck(kayıtlar, checked) "kontrol edildi" işaretidir
 * (useEntryChecks). Kasa satırlarının işlemleri registerPanel'dedir.
 */
export default function DayBook({
  day,
  branchId,
  canAdd,
  canAddCash,
  opening,
  onOpen,
  onOpenNew,
  onCheck,
  registerPanel,
}) {
  const { totals, income, expenses, transfers, collections = [], checks } = day;
  const entries = [...income, ...collections, ...expenses, ...transfers];
  const marked = entries.some(hasMark);
  const rowProps = {
    onOpen,
    onCheck: marked ? (entry, checked) => onCheck([entry], checked) : undefined,
    opening,
    branchId,
  };
  const checkable = entries.filter((entry) => entry.checkable && !entry.cancelledAt);
  const toBank = transfers.filter(({ type }) => TO_BANK_TYPES.includes(type));
  const inAccounts = transfers.filter(({ type }) => ACCOUNT_TYPES.includes(type));
  const inCash = transfers.filter(({ type }) => ![...TO_BANK_TYPES, ...ACCOUNT_TYPES].includes(type));
  return (
    <>
      <Summary totals={totals} />
      {checks && (
        <CheckProgress
          total={checks.total}
          checked={checks.checked}
          left={checkable.filter(({ checkedAt }) => !checkedAt)}
          canCheck={checkable.length > 0}
          onCheck={onCheck}
        />
      )}
      <div className="gunluk-card gunluk-book">
        <Column
          title="Satış"
          entries={income}
          total={formatTRY(totals.sales)}
          tone={SALE_TONE}
          emptyText={`Bu gün için satış girilmemiş.${canAdd ? ' “Satış ekle” ile başlayın.' : ''}`}
          rowProps={rowProps}
        />
        <Column
          title="Gider"
          entries={expenses}
          total={outgoingTRY(totals.expenses)}
          tone={OUT_TONE}
          emptyText="Bu gün için gider girilmemiş."
          rowProps={rowProps}
          extraRow={
            totals.commission > 0 && (
              <li className={`gunluk-row${marked ? ' gunluk-row-indent' : ''}`}>
                <span />
                <span>
                  <b>Banka kesintisi</b>{' '}
                  <span className="gunluk-muted">Kart ödemelerinden bankanın kestiği</span>
                </span>{' '}
                <b className={`gunluk-num ${OUT_TONE}`}>{outgoingTRY(totals.commission)}</b>
              </li>
            )
          }
          note={
            !!branchId &&
            'Banka kesintisi mağazalara bölünmez, yalnızca “Tüm mağazalar” görünümünde yer alır.'
          }
        />
      </div>
      {collections.length > 0 && <Collections entries={collections} totals={totals} rowProps={rowProps} />}
      <div className="gunluk-two">
        <Card title="Kasalar" note="Gün sonunda kasada olması gereken nakit">
          <RegisterPanel registers={day.registers} opening={opening} {...registerPanel} />
        </Card>
        <div className="gunluk-stack">
          <Card title="Bankaya yatanlar" note="Satış toplamına eklenmez, para yer değiştirir">
            {toBank.length > 0 ? (
              <EntryRows entries={toBank} rowProps={rowProps} />
            ) : (
              <p className="gunluk-empty">Bu gün bankaya yatan yok.</p>
            )}
            {!!branchId && (
              <p className="gunluk-muted">Bankaların ödemeleri “Tüm mağazalar” görünümündedir.</p>
            )}
            {canAddCash && (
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
          {inAccounts.length > 0 && (
            <Card title="Hesap hareketleri" note="Satış ya da gider sayılmaz">
              <EntryRows entries={inAccounts} rowProps={rowProps} />
            </Card>
          )}
          {inCash.length > 0 && (
            <Card title="Kasa hareketleri" note="Satış ya da gider sayılmaz">
              <EntryRows entries={inCash} rowProps={rowProps} />
            </Card>
          )}
        </div>
      </div>
    </>
  );
}
