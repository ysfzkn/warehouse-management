import { useCallback, useEffect, useRef, useState } from 'react';
import axios from 'axios';
import { formatPhoneForSubmit } from '../utils/phone';
import { keepSelection, needsOrderDecision, phoneMatchedIds } from '../utils/handover';

const SUGGESTION_DELAY_MS = 400;

const INITIAL = {
  // Önerilerin istendiği ürün ve telefon; formunkinden farklıysa öneriler eskidir.
  key: null,
  // Önerilerin ve kararın ait olduğu soru; istek sürerken `key`den geride kalır.
  answeredKey: null,
  status: 'ready',
  suggestions: [],
  selection: null,
  matchedWhenDecided: [],
  // Verilmiş karar düştü ya da sunucu karar istedi: telefon eşleşmese de yeniden sorulur.
  askAgain: false,
  selectionDropped: false,
};

/**
 * Makbuzun bağlanacağı sipariş: seçilen ürünleri ayırmış siparişleri getirir, kullanıcının
 * kararını tutar ve kararın dayandığı ürün ya da telefon değişince onu gözden geçirir.
 *
 * @param includeDelivered elle fiş, çoktan teslim edilmiş siparişe de ait olabilir
 */
export default function useOrderLink(productIds, phone, includeDelivered = false) {
  // Yarım telefon hiçbir siparişle eşleşmez; her tuşta yeniden sormamak için boş sayılır.
  const customerPhone = formatPhoneForSubmit(phone) || null;
  const key = JSON.stringify([
    [...new Set(productIds)].sort((a, b) => a - b),
    customerPhone,
    includeDelivered,
  ]);

  const [state, setState] = useState(INITIAL);
  // Kaydetme, öneriler gelince güncel kararı görmeli; kapanıştaki `state` o an eskidir.
  const latest = useRef(INITIAL);
  const request = useRef(0);
  const answer = useRef(Promise.resolve());
  const closed = useRef(false);

  const update = useCallback((change) => {
    latest.current = { ...latest.current, ...change };
    setState(latest.current);
  }, []);

  const load = useCallback(() => {
    const current = ++request.current;
    const [ids, requestedPhone, withDelivered] = JSON.parse(key);
    const run = async () => {
      if (ids.length === 0) {
        // Karar durur: depo değişince ürünler yeniden eklenir, geçerliliğine o zaman bakılır.
        update({ key, answeredKey: key, status: 'ready', suggestions: [] });
        return;
      }
      update({ key, status: 'loading' });
      try {
        const res = await axios.post('/api/stock-transfers/order-suggestions', {
          productIds: ids,
          customerPhone: requestedPhone,
          includeDelivered: withDelivered || undefined,
        });
        if (current !== request.current) return;
        const suggestions = Array.isArray(res.data) ? res.data : [];
        const { selection: previous, matchedWhenDecided, askAgain, selectionDropped } = latest.current;
        const selection = keepSelection(previous, matchedWhenDecided, suggestions, Boolean(requestedPhone));
        const dropped = Boolean(previous) && !selection;
        update({
          answeredKey: key,
          status: 'ready',
          suggestions,
          selection,
          askAgain: askAgain || dropped,
          selectionDropped: selectionDropped || (dropped && Boolean(previous.orderId)),
        });
      } catch {
        if (current !== request.current) return;
        if (latest.current.answeredKey === key) {
          // Aynı ürün ve telefon için verilen karar durur, bağlantıyı sunucu zaten denetler. Silinseydi
          // eksik onayı her seferinde yeniden karar ister, makbuz hiç kaydedilemezdi.
          update({ status: 'error' });
          return;
        }
        // Başka ürün ya da telefon için verilmiş, doğrulanamayan karar gönderilmez.
        const hadSelection = Boolean(latest.current.selection);
        update({
          answeredKey: key,
          status: 'error',
          suggestions: [],
          selection: null,
          askAgain: latest.current.askAgain || hadSelection,
        });
      }
    };
    answer.current = run();
    return answer.current;
  }, [key, update]);

  useEffect(() => {
    const timer = setTimeout(() => {
      // Kaydetme beklemeden istemiş olabilir.
      if (latest.current.key !== key) load();
    }, SUGGESTION_DELAY_MS);
    return () => clearTimeout(timer);
  }, [key, load]);

  useEffect(() => {
    closed.current = false;
    return () => {
      closed.current = true;
      request.current += 1;
    };
  }, []);

  const select = useCallback(
    (selection) =>
      update({
        selection,
        matchedWhenDecided: phoneMatchedIds(latest.current.suggestions),
        askAgain: false,
        selectionDropped: false,
      }),
    [update]
  );

  /** Sunucu karar istedi: seçim boşalır, öneriler yenilenir. */
  const askForDecision = useCallback(() => {
    update({ selection: null, askAgain: true });
    return load();
  }, [load, update]);

  /** Formun şu anki hâli için güncel karar; beklerken form değiştiyse ya da kapandıysa `null`. */
  const settle = useCallback(async () => {
    await (latest.current.key === key ? answer.current : load());
    const current = latest.current;
    return !closed.current && current.key === key
      ? { ...current, needsDecision: isDecisionMissing(current) }
      : null;
  }, [key, load]);

  return {
    suggestions: state.suggestions,
    selection: state.selection,
    selectionDropped: state.selectionDropped,
    loading: state.status === 'loading',
    error: state.status === 'error',
    needsDecision: isDecisionMissing(state),
    select,
    reload: load,
    askForDecision,
    settle,
  };
}

const isDecisionMissing = ({ askAgain, suggestions, selection }) =>
  (askAgain && !selection) || needsOrderDecision(suggestions, selection);
