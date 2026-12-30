import React, { useCallback, useEffect, useState } from 'react';
import { formatIsoDateTr } from '../../utils/date';
import { errorMessage, ledgerApi } from '../../utils/ledgerApi';
import ChangeLines from './ChangeLines';

const ACTIONS = { UPDATE: 'düzeltti', CANCEL: 'sildi' };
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
          <ChangeLines before={before} after={after} />
          {reason && <div>Sebep: {reason}</div>}
        </li>
      ))}
    </ul>
  );
}
