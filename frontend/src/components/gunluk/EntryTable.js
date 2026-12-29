import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { entryTexts, placeText, timeOf, typeText } from '../../utils/ledgerEntryTexts';
import { registerNames } from '../../utils/ledgerRegisters';
import { formatTRY } from '../../utils/money';
import BankTag from './BankTag';

/** Renk ve eksi işareti satış ile gider içindir; ötekiler satış ya da gider sayılmaz. */
const TONES = { SALE: 'gunluk-in', EXPENSE: 'gunluk-out' };

function Row({ entry, branchId, onOpen }) {
  const { me, setup } = useLedgerSetup();
  const { date, amount, type, branchName, createdBy, description, cancelledAt } = entry;
  const [title] = entryTexts(entry, registerNames(entry, { setup, branchId }));
  const day = formatShortDayTr(date, me.today);
  const place = placeText(entry);
  const signed = formatTRY(type === 'EXPENSE' ? -amount : amount);
  const Text = cancelledAt ? 's' : 'span';
  const name = [day, typeText(entry), title, formatTRY(amount), cancelledAt && 'iptal edildi,']
    .filter(Boolean)
    .join(', ');
  return (
    <tr>
      <td>
        <span className="gunluk-num">{day}</span>{' '}
        <span className="gunluk-num gunluk-muted">{timeOf(entry)}</span>
      </td>
      <td className="gunluk-wide">{typeText(entry)}</td>
      <td className="gunluk-name">
        <button
          type="button"
          className="btn btn-link gunluk-cell-btn"
          aria-label={`${name} kaydını aç`}
          onClick={() => onOpen(entry)}
        >
          <Text>{title}</Text>
        </button>{' '}
        {cancelledAt && <span className="gunluk-tag">İptal</span>}
        <BankTag entry={entry} />
        {description && description !== title && (
          <span className="gunluk-muted gunluk-under">{description}</span>
        )}
        {/* Telefonda gizlenen sütunların yerine başlığın altında durur. */}
        <span className="gunluk-narrow gunluk-muted">
          {[typeText(entry), place, branchName, createdBy].filter(Boolean).join(' · ')}
        </span>
      </td>
      <td className="gunluk-wide">{place || '—'}</td>
      <td className="gunluk-wide">{branchName ?? '—'}</td>
      <td className="gunluk-wide gunluk-name">{createdBy}</td>
      <td className={`gunluk-num gunluk-right ${(!cancelledAt && TONES[type]) || ''}`.trim()}>
        <Text>{signed}</Text>
      </td>
    </tr>
  );
}

/**
 * Her türden hareketin listesi. Geniş ekranda tablo; telefonda her satır gün, başlık ve tutardan
 * oluşan bir karta iner, kalan bilgiler başlığın altında yazar. branchId: seçili tek mağaza, yoksa
 * null. İptal edilen kayıt üstü çizili ve "İptal" etiketlidir.
 */
export default function EntryTable({ entries, branchId, onOpen }) {
  return (
    <div className="gunluk-scroll">
      <table className="gunluk-table gunluk-table-open">
        <thead>
          <tr>
            <th>Gün</th>
            <th className="gunluk-wide">Tür</th>
            <th>Açıklama</th>
            <th className="gunluk-wide">Ödeme</th>
            <th className="gunluk-wide">Mağaza</th>
            <th className="gunluk-wide">Giren</th>
            <th className="gunluk-right">Tutar</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <Row key={entry.id} entry={entry} branchId={branchId} onOpen={onOpen} />
          ))}
        </tbody>
      </table>
    </div>
  );
}
