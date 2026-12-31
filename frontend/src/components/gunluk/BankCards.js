import React from 'react';
import { itemName } from '../../utils/ledgerItems';
import { countText } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import { IbanLine } from './PaymentFields';

/** amount: okunurken undefined, okunamadıysa null. */
function ReadAmount({ amount }) {
  if (amount === undefined) return <span className="gunluk-muted">yükleniyor…</span>;
  if (amount === null) return <span className="gunluk-muted">alınamadı</span>;
  return <b className="gunluk-num">{formatTRY(amount)}</b>;
}

/** Yöneticiye: kayıtlara göre bakiye ve bankanın eksik bilgileri. */
function AdminLines({ bank, balance, disabled, onEdit }) {
  const noOpening = bank.openingBalance === null || bank.openingBalance === undefined;
  const missing = [noOpening && 'Başlangıç bakiyesi', !bank.iban && 'IBAN'].filter(Boolean);
  return (
    <>
      {!noOpening && (
        <p className="gunluk-account-balance">
          <span>
            <span className="gunluk-muted">Kayıtlara göre bakiye</span>{' '}
            <span className="gunluk-account-hint">Başlangıç + giren − çıkan</span>
          </span>{' '}
          <ReadAmount amount={balance} />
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
 * Banka kartları: bekleyen kart parası, bu ay hesaba giren, IBAN ve yöneticiye bakiye. Kartın üst yarısı
 * bankayı seçer. Havale kart parası gibi beklemez; hesaba giren satırı olmasa kartta hiç görünmezdi.
 *
 * - waitingIn(bank): { total, expectedNet, entries }
 * - accounts: { [bankId]: { incoming, balance } }, okunurken null; bakiye yalnızca yöneticiye gelir
 * - onMovements(bank): bankanın hesap hareketlerini açar
 * - onEdit(bank): eksik bilgiyi girmek için bankanın penceresini açar
 */
export default function BankCards({
  banks,
  waitingIn,
  admin,
  accounts,
  selectedId,
  disabled,
  onSelect,
  onMovements,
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
              <b>{itemName(bank)}</b> <span className="gunluk-muted">Bekleyen kart parası</span>{' '}
              <strong className="gunluk-num">{formatTRY(total)}</strong>{' '}
              <span className="gunluk-muted">
                {entries.length > 0 ? `${countText(entries)} bekliyor` : 'Yatmayı bekleyen ödeme yok'}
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
            <div className="gunluk-account-more">
              <button
                type="button"
                className="gunluk-account-in"
                disabled={disabled}
                onClick={() => onMovements(bank)}
              >
                <span>
                  Bu ay hesaba giren{' '}
                  <span className="gunluk-account-hint">Havale, virman, yatan nakit ve kart parası</span>
                </span>{' '}
                <ReadAmount amount={accounts?.[bank.id]?.incoming} />
              </button>
              {admin && (
                <AdminLines
                  bank={bank}
                  balance={accounts?.[bank.id]?.balance}
                  disabled={disabled}
                  onEdit={onEdit}
                />
              )}
              <IbanLine bankId={bank.id} />
            </div>
          </div>
        );
      })}
    </section>
  );
}
