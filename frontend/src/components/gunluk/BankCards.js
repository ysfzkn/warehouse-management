import React from 'react';
import { itemName } from '../../utils/ledgerItems';
import { countText } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import { IbanLine } from './PaymentFields';

/** balance: bugünkü bakiye; okunurken undefined, okunamadıysa null. */
function Balance({ balance }) {
  if (balance === undefined) return <span className="gunluk-muted">yükleniyor…</span>;
  if (balance === null) return <span className="gunluk-muted">alınamadı</span>;
  return <b className="gunluk-num">{formatTRY(balance)}</b>;
}

/** Yöneticiye: kayıtlara göre bakiye ve bankanın eksik bilgileri. */
function AdminLines({ bank, balance, disabled, onEdit }) {
  const noOpening = bank.openingBalance === null || bank.openingBalance === undefined;
  const missing = [noOpening && 'Başlangıç bakiyesi', !bank.iban && 'IBAN'].filter(Boolean);
  return (
    <>
      {!noOpening && (
        <p className="gunluk-account-balance">
          <span className="gunluk-muted">Kayıtlara göre bakiye</span> <Balance balance={balance} />
        </p>
      )}
      {bank.active && missing.length > 0 && (
        <div className="gunluk-account-missing">
          {missing.map((name) => (
            <button
              key={name}
              type="button"
              className="btn btn-outline-secondary gunluk-row-btn"
              aria-label={`${name} ekle`}
              disabled={disabled}
              onClick={() => onEdit(bank)}
            >
              <span aria-hidden="true">+</span> {name}
            </button>
          ))}
        </div>
      )}
    </>
  );
}

/**
 * Banka kartları: bekleyen kart parası, IBAN ve yöneticiye bakiye. Kartın üst yarısı bankayı seçer.
 *
 * - waitingIn(bank): { total, expectedNet, entries }
 * - balances: yöneticiye { [bankId]: bakiye }, okunurken null; admin değilse kullanılmaz
 * - onEdit(bank): eksik bilgiyi girmek için bankanın penceresini açar
 */
export default function BankCards({
  banks,
  waitingIn,
  admin,
  balances,
  selectedId,
  disabled,
  onSelect,
  onEdit,
}) {
  return (
    <section className="gunluk-accounts" aria-label="Bankalar">
      {banks.map((bank) => {
        const { total, expectedNet, entries } = waitingIn(bank);
        const selected = bank.id === selectedId;
        return (
          <div
            key={bank.id}
            className={`gunluk-account${selected ? ' gunluk-account-on' : ''}`}
            role="group"
            aria-label={itemName(bank)}
          >
            <button
              type="button"
              className="gunluk-account-pick"
              aria-pressed={selected}
              disabled={disabled}
              onClick={() => onSelect(bank)}
            >
              <b>{itemName(bank)}</b> <strong className="gunluk-num">{formatTRY(total)}</strong>{' '}
              <span className="gunluk-muted">
                {entries.length > 0 ? `${countText(entries)} bekliyor` : 'Bekleyen kart parası yok'}
              </span>
              {expectedNet < total && (
                <>
                  {' '}
                  <span className="gunluk-muted">
                    Hesaba geçecek <b className="gunluk-num">{formatTRY(expectedNet)}</b>
                  </span>
                </>
              )}
            </button>
            {(bank.iban || admin) && (
              <div className="gunluk-account-more">
                {admin && (
                  <AdminLines bank={bank} balance={balances?.[bank.id]} disabled={disabled} onEdit={onEdit} />
                )}
                <IbanLine bankId={bank.id} />
              </div>
            )}
          </div>
        );
      })}
    </section>
  );
}
