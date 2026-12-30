import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { formatShortDayTr } from '../../utils/date';
import { entryTexts, netText, placeText, timeOf, typeText } from '../../utils/ledgerEntryTexts';
import { registerNames } from '../../utils/ledgerRegisters';
import { signedTRY, toneOf } from '../../utils/ledgerTones';
import BankTag from './BankTag';
import CheckMark, { hasMark } from './CheckMark';

function Row({ entry, branchId, marked, onOpen, onCheck }) {
  const { me, setup } = useLedgerSetup();
  const { date, type, branchName, createdBy, description, cancelledAt } = entry;
  const [title] = entryTexts(entry, registerNames(entry, { setup, branchId }));
  const day = formatShortDayTr(date, me.today);
  const place = placeText(entry);
  const signed = signedTRY(entry);
  const Text = cancelledAt ? 's' : 'span';
  const name = [day, typeText(entry), title, signed, cancelledAt && 'iptal edildi,']
    .filter(Boolean)
    .join(', ');
  return (
    <tr>
      {marked && (
        <td className="gunluk-tick-cell">
          <CheckMark entry={entry} name={`${day}, ${title}, ${signed}`} onCheck={onCheck} />
        </td>
      )}
      <td className="gunluk-wide">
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
        {netText(entry) && <span className="gunluk-muted gunluk-under">{netText(entry)}</span>}
        {/* Telefonda gizlenen sütunların yerine başlığın altında durur. */}
        <span className="gunluk-narrow gunluk-muted">
          {[`${day} ${timeOf(entry)}`, typeText(entry), place, branchName, createdBy]
            .filter(Boolean)
            .join(' · ')}
        </span>
      </td>
      <td className="gunluk-wide">{place || '—'}</td>
      <td className="gunluk-wide">{branchName ?? '—'}</td>
      <td className="gunluk-wide gunluk-name">{createdBy}</td>
      <td className={`gunluk-num gunluk-right ${cancelledAt ? '' : toneOf(type)}`.trim()}>
        <Text>{signed}</Text>
      </td>
    </tr>
  );
}

/**
 * Her türden hareketin listesi. Geniş ekranda tablo; telefonda her satırda kutu, başlık ve
 * tutar kalır, kalan bilgiler başlığın altında yazar. branchId: seçili tek mağaza, yoksa
 * null. İptal edilen kayıt üstü çizili ve "İptal" etiketlidir. onCheck(entry, checked): "kontrol edildi" kutusu;
 * hiçbir satırda kutu ya da işaret yoksa sütunu çizilmez.
 */
export default function EntryTable({ entries, branchId, onOpen, onCheck }) {
  const marked = entries.some(hasMark);
  return (
    <div className="gunluk-scroll">
      <table className="gunluk-table gunluk-table-open">
        <thead>
          <tr>
            {marked && (
              <th>
                <span className="visually-hidden">Kontrol</span>
              </th>
            )}
            <th className="gunluk-wide">Gün</th>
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
            <Row
              key={entry.id}
              entry={entry}
              branchId={branchId}
              marked={marked}
              onOpen={onOpen}
              onCheck={onCheck}
            />
          ))}
        </tbody>
      </table>
    </div>
  );
}
