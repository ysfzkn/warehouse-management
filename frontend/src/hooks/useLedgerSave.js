import { useRef, useState } from 'react';
import { errorMessage, isStale, isUnanswered } from '../utils/ledgerApi';

/**
 * Bir Günlük penceresinin gönderimi: aynı anda tek istek, sebebi pencerede gösterilen hata.
 * save, isteğin sonucuyla ya da hata olduysa null ile biter. Kayıt bu arada değişmişse
 * onStale(mesaj) çağrılır; güncel hâli yüklemek pencerenin işidir. unansweredMessage, yapılıp
 * yapılmadığı bilinmeyen gönderimde genel bağlantı hatasının yerine geçer.
 * mayBeSaved(): bir gönderimin yanıtı alınamadı, sunucuda yapılmış olabilir. close bu durumda
 * sayfa verisini de yeniler.
 */
export function useLedgerSave({ onClose, onReload }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const running = useRef(false);
  const unanswered = useRef(false);

  const save = async (request, { onStale, unansweredMessage } = {}) => {
    if (running.current) return null;
    running.current = true;
    setBusy(true);
    setError(null);
    try {
      return await request();
    } catch (err) {
      const lost = isUnanswered(err);
      const message = (lost && unansweredMessage) || errorMessage(err);
      setError(message);
      if (lost) unanswered.current = true;
      if (isStale(err) && onStale) await onStale(message);
      return null;
    } finally {
      running.current = false;
      setBusy(false);
    }
  };

  const close = () => {
    onClose();
    if (unanswered.current) onReload();
  };

  return { busy, error, setError, save, close, mayBeSaved: () => unanswered.current };
}
