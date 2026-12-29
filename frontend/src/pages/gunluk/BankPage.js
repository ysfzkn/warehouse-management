import React, { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import EmptyState from '../../components/EmptyState';
import ErrorState from '../../components/ErrorState';
import LedgerLoading from '../../components/gunluk/LedgerLoading';
import PastSettlements from '../../components/gunluk/PastSettlements';
import RefreshProblem from '../../components/gunluk/RefreshProblem';
import SettlementModal from '../../components/gunluk/SettlementModal';
import WaitingSales from '../../components/gunluk/WaitingSales';
import { useEntryList } from '../../hooks/useEntryList';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useRefocus } from '../../hooks/useRefocus';
import { useServerDay } from '../../hooks/useServerDay';
import { isReversedRange, shiftIsoDate } from '../../utils/date';
import { ledgerApi } from '../../utils/ledgerApi';
import { activeFirst, itemName } from '../../utils/ledgerItems';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';

const NOTHING = { total: 0, entries: [] };
const askPending = () => ledgerApi.pending();

function NoBank() {
  const { me } = useLedgerSetup();
  const navigate = useNavigate();
  return (
    <>
      <h1>Banka takibi</h1>
      <div className="gunluk-card">
        <EmptyState
          icon="fas fa-university"
          title="Henüz banka yok"
          description={
            me.admin
              ? 'Kartla satışların hangi bankada beklediğini izlemek için önce bir banka ekleyin.'
              : 'Kartla satışların izlenmesi için bir banka gerekir. Yöneticinizden eklemesini isteyin.'
          }
          actionLabel={me.admin ? 'Mağazalar ve yetkiler' : undefined}
          onAction={() => navigate('/gunluk/magazalar')}
        />
      </div>
    </>
  );
}

function BankCards({ banks, waitingIn, selectedId, disabled, onSelect }) {
  return (
    <section className="gunluk-banks" aria-label="Bankalar">
      {banks.map((bank) => {
        const { total, entries } = waitingIn(bank);
        return (
          <button
            key={bank.id}
            type="button"
            className="gunluk-bank"
            aria-pressed={bank.id === selectedId}
            disabled={disabled}
            onClick={() => onSelect(bank)}
          >
            <b>{itemName(bank)}</b>
            <strong className="gunluk-num">{formatTRY(total)}</strong>
            <span className="gunluk-muted">{entries.length} satış bekliyor</span>
          </button>
        );
      })}
    </section>
  );
}

/** banks: tanımlı bankalar, en az bir tane; bekleyeni olmayan da geçmiş ödemeleri için durur. */
function BankScreen({ banks }) {
  const { me } = useLedgerSetup();
  // Baştan tutulur: tanımlar yenilenip sıra değişince sayfa kendiliğinden başka bankaya geçmesin.
  const [pickedBank, setPickedBank] = useState(() => banks[0].id);
  const bank = banks.find(({ id }) => id === pickedBank) ?? banks[0];
  const [picked, setPicked] = useState([]);
  // null: varsayılan son 30 gün; gün değişince dönem de kayar.
  const [pickedRange, setPickedRange] = useState(null);
  const range = pickedRange ?? { from: shiftIsoDate(me.today, -29), to: me.today };

  const { data: pending, error, reload: reloadPending } = useLedgerRead(askPending);
  const settlements = useEntryList(
    isReversedRange(range) ? null : { type: 'BANK_SETTLEMENT', bankId: bank.id, ...range }
  );
  const waitingTitle = useRef(null);
  const allBox = useRef(null);
  const refocus = useRefocus(() => allBox.current ?? waitingTitle.current);
  const reload = async () => {
    await Promise.all([reloadPending(), settlements.reload()]);
    refocus();
  };
  const { show, openEntry, isOpen, element: openWindow } = useLedgerWindow(reload);
  const { opening, askDay } = useServerDay({ pageKey: bank.id, isOpen });

  // Ödemesi işlenen satış, ödeme geri alınınca kendiliğinden seçili gelmesin.
  useEffect(() => {
    if (!pending) return;
    const waiting = pending.flatMap(({ entries }) => entries.map(({ id }) => id));
    setPicked((ids) => ids.filter((id) => waiting.includes(id)));
  }, [pending]);

  const waitingIn = ({ id }) => pending.find(({ bankId }) => bankId === id) ?? NOTHING;
  const selectBank = ({ id }) => {
    if (id === bank.id) return;
    setPickedBank(id);
    setPicked([]);
  };
  const settle = (sales) =>
    askDay('BANK_SETTLEMENT', (fresh) => show(SettlementModal, { bank, sales, date: fresh.me.today }));

  return (
    <>
      <div>
        <h1>
          Bankalarda bekleyen
          {pending && (
            <>
              : <span className="gunluk-num">{formatTRY(sumAmounts(pending.map(({ total }) => total)))}</span>
            </>
          )}
        </h1>
        <p className="gunluk-muted">
          Kartla satılan ama henüz hesaba geçmeyen para, {me.admin ? 'bütün' : 'gördüğünüz'} mağazalar
        </p>
      </div>
      <p className="visually-hidden" role="status">
        {opening && 'Pencere açılıyor…'}
      </p>
      {error && pending && <RefreshProblem error={error} onRetry={reloadPending} />}
      {error && !pending && (
        <div className="gunluk-card">
          <ErrorState title="Bekleyen satışlar yüklenemedi" description={error} onRetry={reloadPending} />
        </div>
      )}
      {!error && !pending && <LedgerLoading />}
      {pending && (
        <>
          <BankCards
            banks={banks}
            waitingIn={waitingIn}
            selectedId={bank.id}
            disabled={!!opening}
            onSelect={selectBank}
          />
          <WaitingSales
            bankName={bank.name}
            sales={waitingIn(bank).entries}
            picked={picked}
            onPick={setPicked}
            opening={opening}
            onOpen={openEntry}
            onSettle={settle}
            titleRef={waitingTitle}
            allRef={allBox}
          />
          <PastSettlements
            bankName={bank.name}
            range={range}
            onRange={setPickedRange}
            list={settlements}
            onOpen={openEntry}
            disabled={!!opening}
          />
        </>
      )}
      {openWindow}
    </>
  );
}

/** Banka takibi: kart satışlarının hangi bankada beklediği ve bankaların yatırdığı toplu ödemeler. */
export default function BankPage() {
  const { setup } = useLedgerSetup();
  return setup.banks.length > 0 ? <BankScreen banks={activeFirst(setup.banks)} /> : <NoBank />;
}
