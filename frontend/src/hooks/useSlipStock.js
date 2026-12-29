import { useCallback, useEffect, useRef, useState } from 'react';
import axios from 'axios';

const CORRECTIONS_DELAY_MS = 400;

const INITIAL = {
  // Düzeltmelerin istendiği depo, tarih ve ürünler; `answeredKey` yanıtın ait olduğu sorudur.
  key: null,
  answeredKey: null,
  status: 'ready',
  corrections: [],
  // Kalem başına seçim ve dayandığı düzeltmeler.
  choices: {},
};

/**
 * Elle fişin tarihinden sonra stoğu elle düzeltilmiş ürünler ve kalemlerin stok seçimi.
 *
 * Seçim, kullanıcının gördüğü düzeltmelere bağlıdır: araya yenisi girerse ya da fişin tarihi veya
 * deposu değişince başka düzeltmeler çıkarsa geçerliliğini yitirir ve yeniden sorulur.
 *
 * @param warehouseId, handedOverAt biri boşsa düzeltme aranmaz; sorulacak fiş yok demektir
 */
export default function useSlipStock({ warehouseId, handedOverAt, productIds }) {
  const ids = [...new Set(productIds)].sort((a, b) => a - b);
  const key =
    warehouseId && handedOverAt && ids.length > 0
      ? JSON.stringify({ warehouseId, handedOverAt, productIds: ids })
      : null;

  const [state, setState] = useState(INITIAL);
  // Kaydetme güncel düzeltmeleri görmeli; kapanıştaki `state` o an eskidir.
  const latest = useRef(INITIAL);
  const request = useRef(0);

  const update = useCallback((change) => {
    latest.current = { ...latest.current, ...change };
    setState(latest.current);
  }, []);

  const load = useCallback(async () => {
    const current = ++request.current;
    if (key === null) {
      update({ key, answeredKey: key, status: 'ready', corrections: [] });
      return;
    }
    update({ key, status: 'loading' });
    try {
      const res = await axios.post('/api/stock-transfers/slip-corrections', JSON.parse(key));
      if (current !== request.current) return;
      const corrections = Array.isArray(res.data) ? res.data : [];
      update({ answeredKey: key, status: 'ready', corrections });
    } catch {
      if (current === request.current) update({ status: 'error' });
    }
  }, [key, update]);

  useEffect(() => {
    const timer = setTimeout(() => {
      if (latest.current.key !== key) load();
    }, CORRECTIONS_DELAY_MS);
    return () => clearTimeout(timer);
  }, [key, load]);

  useEffect(
    () => () => {
      request.current += 1;
    },
    []
  );

  /** Düzeltmeleri yeniden okur: form açıkken stok bir kez daha düzeltilmiş olabilir. */
  const settle = useCallback(async () => {
    await load();
    return viewOf(latest.current, key);
  }, [key, load]);

  const view = viewOf(state, key);
  const choose = (lineId, productId, value) =>
    update({
      choices: { ...latest.current.choices, [lineId]: { value, basis: view.basisOf(productId) } },
    });

  return {
    ...view,
    choose,
    reload: load,
    settle,
    loading: state.status === 'loading',
    error: key !== null && state.key === key && state.status === 'error',
  };
}

/** Bir anın düzeltmeleri ve hâlâ geçerli seçimleri. */
const viewOf = ({ answeredKey, corrections, choices }, key) => {
  const correctionsOf = (productId) =>
    answeredKey === key ? corrections.filter((correction) => correction.productId === productId) : [];
  const basisOf = (productId) => JSON.stringify(correctionsOf(productId));
  return {
    correctionsOf,
    basisOf,
    decisionOf: (lineId, productId) => {
      const choice = choices[lineId];
      const valid = choice && correctionsOf(productId).length > 0 && choice.basis === basisOf(productId);
      return valid ? choice.value : null;
    },
  };
};
