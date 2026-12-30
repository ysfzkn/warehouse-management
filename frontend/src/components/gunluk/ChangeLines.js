import React from 'react';
import { formatIsoDateTr } from '../../utils/date';
import { SALE_METHODS } from '../../utils/ledgerMethods';
import { formatTRY } from '../../utils/money';

const FIELDS = [
  ['date', 'Tarih', formatIsoDateTr],
  ['amount', 'Tutar', formatTRY],
  ['downPayment', 'Peşinat', formatTRY],
  ['method', 'Ödeme şekli', (method) => SALE_METHODS[method]],
  ['branchName', 'Mağaza'],
  ['registerName', 'Kasa'],
  ['counterRegisterName', 'Karşı kasa'],
  ['bankName', 'Banka'],
  ['counterBankName', 'Paranın geçtiği banka'],
  ['expectedCommission', 'Banka kesintisi', formatTRY],
  ['customerName', 'Müşteri'],
  ['customerPhone', 'Telefon'],
  ['categoryName', 'Gider türü'],
  ['description', 'Açıklama'],
  ['expected', 'Kasada olması gereken', formatTRY],
  ['counted', 'Sayılan', formatTRY],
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

/** Bir düzeltmede değişen alanlar: "Tutar: eski → yeni". after yoksa (silme) bir şey çizilmez. */
export default function ChangeLines({ before, after }) {
  if (!after) return null;
  return (
    <>
      {FIELDS.filter(([field]) => (before?.[field] ?? null) !== (after[field] ?? null)).map(
        ([field, label, format]) => (
          <div key={field}>
            {label}: {text(before?.[field], format)} → {text(after[field], format)}
          </div>
        )
      )}
      {changedLines(before, after).map(([seq, from, to]) => (
        <div key={seq}>
          {seq}. taksit: {from} → {to}
        </div>
      ))}
    </>
  );
}
