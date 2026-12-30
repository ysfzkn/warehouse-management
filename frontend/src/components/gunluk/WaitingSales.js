import React, { useId } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { canSettle, countText, sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import OpenButton from './OpenButton';
import SalesTable from './SalesTable';

const hintFor = (sales, pickable) => {
  if (!sales.length) return null;
  if (!pickable.length) return 'Yatan parayı kaydın mağazasını yöneten kişi işler.';
  const some = 'Yalnızca yönettiğiniz mağazaların kayıtlarını seçebilirsiniz.';
  return `Bankanın yatırdığı ödemenin içindeki kayıtları seçin.${pickable.length < sales.length ? ` ${some}` : ''}`;
};

/**
 * Bir bankanın ödeme bekleyen kayıtları ve ödemeye seçilenler: kart satışı, kartla taksit
 * tahsilatı ve devreden alacak. Seçim satır satır yetkiye bakar.
 *
 * - picked: seçili id'ler, onPick(ids) yeni seçim; listede olmayan ya da seçilemeyen id sayılmaz
 * - onOpen(sale) kaydın penceresini, onSettle(selected) ödeme penceresini açar
 * - opening: beklenen düğme (useServerDay)
 * - titleRef, allRef: başlık ve "Hepsini seç" kutusu; basılan düğme kalkınca odak bunlara döner
 */
export default function WaitingSales({
  bankName,
  sales,
  picked,
  onPick,
  opening,
  onOpen,
  onSettle,
  titleRef,
  allRef,
}) {
  const { me } = useLedgerSetup();
  const titleId = useId();
  const pickable = sales.filter(canSettle(me));
  const selected = pickable.filter(({ id }) => picked.includes(id));
  const total = formatTRY(sumAmounts(selected.map(({ amount }) => amount)));
  const hint = hintFor(sales, pickable);

  const clear = () => {
    onPick([]);
    allRef.current.focus(); // Basılan düğme kapanır; odak sayfanın başına düşmesin.
  };

  return (
    <section className="gunluk-card" aria-labelledby={titleId}>
      <div className="gunluk-bar gunluk-pick-bar">
        <h2 ref={titleRef} id={titleId} className="gunluk-grow" tabIndex={-1}>
          {bankName}, bekleyen kart parası
        </h2>
        {pickable.length > 0 && (
          <>
            <span className="gunluk-muted" role="status">
              {selected.length > 0 ? `${countText(selected)} seçildi` : 'Kayıt seçilmedi'}
            </span>
            {/* Seçim yokken de yerinde durur: çubuk büyüyüp listeyi parmağın altından kaydırmasın. */}
            <button
              type="button"
              className="btn btn-link gunluk-row-btn"
              disabled={!!opening || !selected.length}
              onClick={clear}
            >
              Seçimi temizle
            </button>
            <OpenButton
              type="BANK_SETTLEMENT"
              className="btn-primary"
              opening={opening}
              disabled={!selected.length}
              onOpen={() => onSettle(selected)}
            >
              Yatan parayı işle{selected.length > 0 && ` · ${total}`}
            </OpenButton>
          </>
        )}
      </div>
      {hint && <p className="gunluk-muted">{hint}</p>}
      {sales.length > 0 ? (
        <SalesTable
          sales={sales}
          onOpen={onOpen}
          disabled={!!opening}
          withNet
          picking={{ pickable, selected, onPick, allRef }}
        />
      ) : (
        <p className="gunluk-empty">
          {me.admin
            ? 'Bu bankada bekleyen kayıt yok.'
            : 'Gördüğünüz mağazaların bu bankada bekleyen kaydı yok.'}
        </p>
      )}
    </section>
  );
}
