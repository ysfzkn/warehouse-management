import React, { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import EmptyState from '../../components/EmptyState';
import ErrorState from '../../components/ErrorState';
import BankCards from '../../components/gunluk/BankCards';
import BankInWindow from '../../components/gunluk/BankInWindow';
import BankModal from '../../components/gunluk/BankModal';
import BankMoveModal from '../../components/gunluk/BankMoveModal';
import BankMovements from '../../components/gunluk/BankMovements';
import BankOutWindow from '../../components/gunluk/BankOutWindow';
import BankTabs from '../../components/gunluk/BankTabs';
import LedgerLoading from '../../components/gunluk/LedgerLoading';
import OpenButton from '../../components/gunluk/OpenButton';
import PastSettlements from '../../components/gunluk/PastSettlements';
import RefreshProblem from '../../components/gunluk/RefreshProblem';
import SettlementModal from '../../components/gunluk/SettlementModal';
import WaitingSales from '../../components/gunluk/WaitingSales';
import { useAdminToast } from '../../components/AdminToast';
import { useBankMovements } from '../../hooks/useBankMovements';
import { useEntryList } from '../../hooks/useEntryList';
import { useLedgerRead } from '../../hooks/useLedgerRead';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useRefocus } from '../../hooks/useRefocus';
import { useServerDay } from '../../hooks/useServerDay';
import { isReversedRange, monthToDate, shiftIsoDate } from '../../utils/date';
import { ledgerApi } from '../../utils/ledgerApi';
import { activeFirst } from '../../utils/ledgerItems';
import { writableStores } from '../../utils/ledgerRegisters';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import './gunluk-banka.css';

const NOTHING = { total: 0, entries: [] };
const TABS = [
  { id: 'waiting', name: 'Bekleyen kart parası' },
  { id: 'movements', name: 'Hesap hareketleri' },
];

const askPending = () => ledgerApi.pending();
const askDayView = (query) => ledgerApi.day(query);

/** Dönemde hesaba giren ve bakiye. Okunamayan bankanınki null kalır, ötekiler yine görünür. */
const askAccounts = async ({ bankIds, ...period }) =>
  Object.fromEntries(
    await Promise.all(
      bankIds.map(async (id) => {
        try {
          const { totals } = (await ledgerApi.bankMovements(id, { ...period, size: 1 })).metadata;
          return [id, { incoming: totals.in, balance: totals.balance ?? null }];
        } catch {
          return [id, { incoming: null, balance: null }];
        }
      })
    )
  );

function NoBank() {
  const { me } = useLedgerSetup();
  const navigate = useNavigate();
  return (
    <>
      <h1>Bankalar</h1>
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

/** Kayıt düğmeleri; basılamayanın sebebi altında yazar. */
function BankActions({ canAdd, opening, onOpen }) {
  const { me, setup } = useLedgerSetup();
  const canTransfer = setup.banks.filter(({ active }) => active).length > 1;
  return (
    <>
      {(canAdd || me.admin) && (
        <div className="gunluk-bar gunluk-day-tools gunluk-bank-tools">
          {canAdd && (
            <>
              <OpenButton type="BANK_IN" className="btn-primary" opening={opening} onOpen={onOpen}>
                Havale geldi
              </OpenButton>
              <OpenButton type="BANK_OUT" className="btn-outline-secondary" opening={opening} onOpen={onOpen}>
                Ödeme yap
              </OpenButton>
            </>
          )}
          {me.admin && (
            <OpenButton
              type="BANK_TRANSFER"
              className="btn-outline-secondary"
              opening={opening}
              disabled={!canTransfer}
              onOpen={onOpen}
            >
              Virman
            </OpenButton>
          )}
        </div>
      )}
      {!canAdd && (
        <p className="gunluk-muted gunluk-line">
          {me.admin
            ? 'Havale ve ödeme girmek için önce “Mağazalar ve yetkiler” ekranından bir mağaza ekleyin.'
            : 'Havale ve ödeme girmek için etkin bir mağazada “Kayıt girer” yetkisi gerekir.'}
        </p>
      )}
      {me.admin && !canTransfer && (
        <p className="gunluk-muted gunluk-line">Virman için en az iki etkin banka gerekir.</p>
      )}
    </>
  );
}

/** banks: tanımlı bankalar, en az bir tane; bekleyeni olmayan da geçmiş ödemeleri için durur. */
function BankScreen({ banks }) {
  const { me, setup, reload: reloadSetup } = useLedgerSetup();
  const toast = useAdminToast();
  // Baştan tutulur: tanımlar yenilenip sıra değişince sayfa kendiliğinden başka bankaya geçmesin.
  const [pickedBank, setPickedBank] = useState(() => banks[0].id);
  const bank = banks.find(({ id }) => id === pickedBank) ?? banks[0];
  const [tab, setTab] = useState('waiting');
  const [picked, setPicked] = useState([]);
  // null: varsayılan son 30 gün, hareketlerde bu ay; gün değişince dönem de kayar.
  const [pickedRange, setPickedRange] = useState(null);
  const [pickedPeriod, setPickedPeriod] = useState(null);
  const range = pickedRange ?? { from: shiftIsoDate(me.today, -29), to: me.today };
  const period = pickedPeriod ?? monthToDate(me.today);
  const pickPeriod = (next) => {
    const { from, to } = monthToDate(me.today);
    setPickedPeriod(next.from === from && next.to === to ? null : next);
  };

  const { data: pending, error, reload: reloadPending } = useLedgerRead(askPending);
  // Görünmeyen sekmenin listesi istenmez; açılınca okunur.
  const settlements = useEntryList(
    tab !== 'waiting' || isReversedRange(range)
      ? null
      : { type: 'BANK_SETTLEMENT', bankId: bank.id, ...range }
  );
  const movements = useBankMovements(
    tab !== 'movements' || isReversedRange(period) ? null : { bankId: bank.id, ...period }
  );
  const accounts = useLedgerRead(askAccounts, {
    bankIds: banks.map(({ id }) => id),
    ...monthToDate(me.today),
  });
  // Yalnızca bugün hangi kasaların kapandığı için; okunamazsa eklemeyi sunucu denetler.
  const day = useLedgerRead(askDayView, { date: me.today });
  const lockedIds = ((!day.stale && day.data?.registers) || [])
    .filter(({ locked }) => locked)
    .map(({ registerId }) => registerId);

  const waitingTitle = useRef(null);
  const movementsTitle = useRef(null);
  const allBox = useRef(null);
  // Telefonda liste kartların altında, ekranın dışında kalır; odak onu görünür yere getirir.
  const [movementsAsked, setMovementsAsked] = useState(0);
  useEffect(() => {
    if (movementsAsked) movementsTitle.current?.focus();
  }, [movementsAsked]);
  const refocus = useRefocus(() => allBox.current ?? waitingTitle.current ?? movementsTitle.current);
  const reload = async () => {
    await Promise.all([
      reloadPending(),
      settlements.reload(),
      movements.reload(),
      accounts.reload(),
      day.reload(),
    ]);
    refocus();
  };
  const {
    show,
    openEntry,
    isOpen,
    element: openWindow,
  } = useLedgerWindow(reload, { closedDay: { date: me.today, registerIds: lockedIds } });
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
  /** Karttaki tutar bu ayındır; liste de o dönemle açılır. */
  const openMovements = (item) => {
    selectBank(item);
    setPickedPeriod(null);
    setTab('movements');
    setMovementsAsked((count) => count + 1);
  };
  const settle = (sales) =>
    askDay('BANK_SETTLEMENT', (fresh) => show(SettlementModal, { bank, sales, date: fresh.me.today }));

  const openMove = (type) =>
    askDay(type, (fresh) => {
      const date = fresh.me.today;
      if (type === 'BANK_TRANSFER') {
        show(BankMoveModal, { type, date, preset: { bankId: bank.id } });
        return;
      }
      if (!writableStores({ ...fresh, date }).length) {
        toast.warning('Kayıt ekleyebileceğiniz bir mağaza kalmadı.');
        return;
      }
      show(type === 'BANK_IN' ? BankInWindow : BankOutWindow, { bank, date, branchId: null });
    });
  const editBank = (item) =>
    show(BankModal, { item }, async () => {
      if (!(await reloadSetup())) toast.warning('Kaydedildi ama liste yenilenemedi. Sayfayı yenileyin.');
    });
  // Hesap hareketinin kasayla ilgisi yoktur; kasa kapalıyken ya da hiç yokken de girilir.
  const canAdd = writableStores({ me, setup, date: me.today }).length > 0;
  const totalNet = pending && sumAmounts(pending.map(({ total, expectedNet }) => expectedNet ?? total));
  const total = pending && sumAmounts(pending.map((waiting) => waiting.total));

  return (
    <>
      <div className="gunluk-bar">
        <h1>Bankalar</h1>
        <BankActions canAdd={canAdd} opening={opening} onOpen={openMove} />
      </div>
      {pending && (
        <p className="gunluk-muted">
          Bankalarda bekleyen <b className="gunluk-num">{formatTRY(total)}</b>
          {totalNet < total && (
            <>
              , hesaba geçecek <b className="gunluk-num">{formatTRY(totalNet)}</b>
            </>
          )}
          . Kartla alınan ama henüz hesaba geçmeyen para, {me.admin ? 'bütün' : 'gördüğünüz'} mağazalar.
        </p>
      )}
      <p className="visually-hidden" role="status">
        {opening && 'Pencere açılıyor…'}
      </p>
      {error && pending && <RefreshProblem error={error} onRetry={reloadPending} />}
      {error && !pending && (
        <div className="gunluk-card">
          <ErrorState title="Bekleyen kart parası yüklenemedi" description={error} onRetry={reloadPending} />
        </div>
      )}
      {!error && !pending && <LedgerLoading />}
      {pending && (
        <>
          <BankCards
            banks={banks}
            waitingIn={waitingIn}
            admin={me.admin}
            accounts={accounts.data}
            selectedId={bank.id}
            disabled={!!opening}
            onSelect={selectBank}
            onMovements={openMovements}
            onEdit={editBank}
          />
          <BankTabs label={bank.name} tabs={TABS} value={tab} onChange={setTab} disabled={!!opening}>
            {tab === 'waiting' ? (
              <>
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
            ) : (
              <BankMovements
                bankName={bank.name}
                range={period}
                onRange={pickPeriod}
                list={movements}
                onOpen={openEntry}
                disabled={!!opening}
                titleRef={movementsTitle}
              />
            )}
          </BankTabs>
        </>
      )}
      {openWindow}
    </>
  );
}

/** Bankalar: bekleyen kart parası, toplu ödemeler ve hesaplara giren çıkan para. */
export default function BankPage() {
  const { setup } = useLedgerSetup();
  return setup.banks.length > 0 ? <BankScreen banks={activeFirst(setup.banks)} /> : <NoBank />;
}
