import React, { useCallback, useEffect, useState } from 'react';
import { formatIsoDateTr } from '../../utils/date';
import { errorMessage, ledgerApi } from '../../utils/ledgerApi';
import { SALE_METHODS } from '../../utils/ledgerMethods';
import { formatTRY } from '../../utils/money';

const ACTIONS = { UPDATE: 'düzeltti', CANCEL: 'iptal etti' };
const FIELDS = [
  ['date', 'Tarih', formatIsoDateTr],
  ['amount', 'Tutar', formatTRY],
  ['downPayment', 'Peşinat', formatTRY],
  ['method', 'Ödeme şekli', (method) => SALE_METHODS[method]],
  ['registerName', 'Kasa'],
  ['counterRegisterName', 'Karşı kasa'],
  ['bankName', 'Banka'],
  ['counterBankName', 'Paranın geçtiği banka'],
  ['expectedCommission', 'Banka kesintisi', formatTRY],
  ['customerName', 'Müşteri'],
  ['customerPhone', 'Telefon'],
  ['categoryName', 'Gider türü'],
  ['description', 'Açıklama'],
];

const lineText = (line) => (line ? `${formatIsoDateTr(line.dueDate)} ${formatTRY(line.amount)}` : 'yok');

/** Vade değişiminde yalnızca değişen, eklenen ve kaldırılan taksitler; sıra listedeki yeridir. */
const changedLines = (before, after) => {
  const [old, now] = [before?.instalments ?? [], after.instalments ?? []];
  return Array.from({ length: Math.max(old.length, now.length) }, (_, index) => index)
    .map((index) => [index + 1, lineText(old[index]), lineText(now[index])])
    .filter(([, from, to]) => from !== to);
};

const text = (value, format = String) => (value === null || value === undefined ? 'boş' : format(value));

/** "2026-12-28T10:15:30.123456" → "28.12.2026 10:15"; sunucu İstanbul saatini dilimsiz gönderir. */
export const formatLedgerTime = (value) => `${formatIsoDateTr(value.slice(0, 10))} ${value.slice(11, 16)}`;

/** Kaydın düzeltmeleri ve iptali, eskiden yeniye. Kayıt değişince yenilemek için key verin. */
export default function EntryHistory({ entryId }) {
  const [changes, setChanges] = useState(null);
  const [error, setError] = useState(null);

  const load = useCallback(async () => {
    setError(null);
    try {
      setChanges(await ledgerApi.entryHistory(entryId));
    } catch (err) {
      setError(errorMessage(err));
    }
  }, [entryId]);
  useEffect(() => {
    load();
  }, [load]);

  if (error) {
    return (
      <div className="gunluk-muted">
        <p>{error}</p>
        <button type="button" className="btn btn-outline-secondary" onClick={load}>
          Geçmişi yeniden yükle
        </button>
      </div>
    );
  }
  if (!changes) return <p className="gunluk-muted">Geçmiş yükleniyor…</p>;
  if (!changes.length) return <p className="gunluk-muted">Bu kayıt hiç değiştirilmedi.</p>;
  return (
    <ul className="gunluk-history gunluk-muted" aria-label="Kaydın geçmişi">
      {changes.map(({ action, changedBy, changedAt, reason, before, after }) => (
        <li key={`${changedAt} ${action}`}>
          <b>
            {changedBy} {ACTIONS[action]}, {formatLedgerTime(changedAt)}
          </b>
          {after &&
            FIELDS.filter(([field]) => (before?.[field] ?? null) !== (after[field] ?? null)).map(
              ([field, label, format]) => (
                <div key={field}>
                  {label}: {text(before?.[field], format)} → {text(after[field], format)}
                </div>
              )
            )}
          {after &&
            changedLines(before, after).map(([seq, from, to]) => (
              <div key={seq}>
                {seq}. taksit: {from} → {to}
              </div>
            ))}
          {reason && <div>Sebep: {reason}</div>}
        </li>
      ))}
    </ul>
  );
}
