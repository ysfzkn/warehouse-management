import React, { useId, useState } from 'react';
import { isReversedRange, isWrittenDate } from '../../utils/date';
import LedgerField from './LedgerField';

/** Yıl yazılırken alan 0002, 0020 gibi yıllar bildirir; tarih tamamlanana kadar burada bekler. */
function Day({ label, value, onChange, required, ...input }) {
  // Yazılırken değer dışarıdan değişirse (süzgeç temizlendi, geri dönüldü) yarım tarih düşer.
  const [typing, setTyping] = useState(null);
  const unfinished = typing?.over === value ? typing.text : null;
  const change = (text) => {
    if (text ? isWrittenDate(text) : !required) {
      setTyping(null);
      onChange(text);
    } else setTyping({ over: value, text });
  };
  return (
    <LedgerField
      {...input}
      label={label}
      type="date"
      value={unfinished ?? value}
      onChange={change}
      problem={unfinished ? 'Yılı dört haneyle yazın, örneğin 2026.' : ''}
    />
  );
}

/**
 * Başlangıç ve bitiş günü. range: { from, to }; boş uç "süzgeç yok" demektir, required ise boş uç
 * bildirilmez ve son tarih geçerli kalır. Ters aralık olduğu gibi bildirilir, sebebi burada yazar;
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
