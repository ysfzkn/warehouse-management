import React, { useCallback, useEffect, useId, useRef, useState } from 'react';
import { isReversedRange, isWrittenDate } from '../../utils/date';
import LedgerField from './LedgerField';

const WAIT_MS = 600;

/**
 * Tek gün alanı. Tarih alanı yazılırken her rakamda tam bir tarih bildirir: "15" için önce ayın 1'i, yıl için 0002,
 * 0020. Yazılan, ara verilince ya da alandan çıkınca bir kez uygulanır; o zamana kadar burada bekler.
 */
export function Day({ label, value, onChange, required, ...input }) {
  // Yazılırken değer dışarıdan değişirse (süzgeç temizlendi, geri dönüldü) bekleyen tarih düşer.
  const [typing, setTyping] = useState(null);
  const typed = typing?.over === value ? typing.text : null;
  const ready = typed !== null && (typed ? isWrittenDate(typed) : !required);
  const latest = useRef(onChange);
  useEffect(() => {
    latest.current = onChange;
  });

  const apply = useCallback((text) => {
    setTyping(null);
    latest.current(text);
  }, []);
  useEffect(() => {
    if (!ready) return undefined;
    const timer = setTimeout(() => apply(typed), WAIT_MS);
    return () => clearTimeout(timer);
  }, [ready, typed, apply]);

  const onBlur = ({ relatedTarget }) => {
    // Düğmeye basılırken sonuçlar yer değiştirirse tıklama boşa gider; o zaman süre beklenir.
    if (ready && !(relatedTarget instanceof HTMLButtonElement)) apply(typed);
    // Boş bırakılan zorunlu alan "sınır yok" sanılmasın, geçerli tarih geri gelir.
    if (typed === '' && required) setTyping(null);
  };

  return (
    <LedgerField
      {...input}
      label={label}
      type="date"
      value={typed ?? value}
      onChange={(text) => setTyping(text === value ? null : { over: value, text })}
      onBlur={onBlur}
      problem={typed && !ready ? 'Yılı dört haneyle yazın, örneğin 2026.' : ''}
    />
  );
}

/**
 * Başlangıç ve bitiş günü. range: { from, to }; boş uç "süzgeç yok" demektir, required ise boş uç
 * bildirilmez ve son tarih geçerli kalır. Bekleyen tarihi de bırakmak için key değiştirilir. Ters aralık olduğu gibi bildirilir, sebebi burada yazar;
 * sayfa ters aralığı (isReversedRange) sunucuya sormaz.
 */
export default function DateRange({ range, onRange, max, required = false }) {
  const problemId = useId();
  const { from, to } = range;
  const reversed = isReversedRange(range);
  const field = { max, required, invalidBy: reversed ? problemId : undefined };
  return (
    <>
      <Day {...field} label="Başlangıç" value={from} onChange={(value) => onRange({ from: value, to })} />
      <Day {...field} label="Bitiş" value={to} onChange={(value) => onRange({ from, to: value })} />
      {reversed && (
        <p id={problemId} className="gunluk-error gunluk-line" role="alert">
          Başlangıç, bitişten sonra olamaz. Tarihlerden birini düzeltin.
        </p>
      )}
    </>
  );
}
