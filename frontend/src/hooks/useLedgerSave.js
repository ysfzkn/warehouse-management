import { useRef, useState } from 'react';
import { errorMessage, isStale, isUnanswered } from '../utils/ledgerApi';

/**
 * Güncel hâli pencereye yüklendikten sonraki mesaj. Sunucunun metni "yenileyin" dediği için yerine
 * geçer; advice, o pencerede şimdi yapılabilecek olandır.
 */
export const freshlyLoaded = (advice) => `Bu kayıt siz açtıktan sonra değişti. Güncel hâli yüklendi${advice}`;

/**
 * Bir Günlük penceresinin gönderimi: aynı anda tek istek, sebebi pencerede gösterilen hata.
 * save, isteğin sonucuyla ya da hata olduysa null ile biter. Kayıt bu arada değişmişse
 * onStale() çağrılır; güncel hâli yüklemek ve freshlyLoaded ile bildirmek pencerenin işidir. unansweredMessage, yapılıp
 * yapılmadığı bilinmeyen gönderimde genel bağlantı hatasının yerine geçer. onRefused(errorCode),
 * sunucu başka bir sebeple açıkça reddettiğinde çağrılır.
 * recheck(errorCode) verilirse her açık rette bu ikisinin yerine geçer ve bitene kadar pencere
 * kilitli kalır: seçilenler bu arada değişmişse eski hâliyle yeniden gönderilemesin.
 * mayBeSaved(): bir gönderimin yanıtı alınamadı, sunucuda yapılmış olabilir. close bu durumda
 * sayfa verisini de yeniler.
 */
export function useLedgerSave({ onClose, onReload }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const running = useRef(false);
  const unanswered = useRef(false);

  const save = async (request, { onStale, onRefused, recheck, unansweredMessage } = {}) => {
    if (running.current) return null;
    running.current = true;
    setBusy(true);
    setError(null);
    try {
      return await request();
    } catch (err) {
      const lost = isUnanswered(err);
      setError((lost && unansweredMessage) || errorMessage(err));
      if (lost) unanswered.current = true;
      else if (recheck) await recheck(err.response.data?.errorCode);
      else if (isStale(err) && onStale) await onStale();
      else onRefused?.(err.response.data?.errorCode);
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
