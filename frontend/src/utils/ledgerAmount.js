/**
 * Günlük tutarları. Yazım belirsizse tahmin edilmez: yanlış okunan tutar uyarısız deftere geçer.
 */
const THOUSANDS = '[1-9]\\d{0,2}(?:\\.\\d{3})+';
const WITH_COMMA = new RegExp(`^(?:\\d+|${THOUSANDS}),\\d{1,2}$`);
const GROUPED = new RegExp(`^${THOUSANDS}$`);
const PLAIN = /^\d+(?:\.\d{1,2})?$/;

/** "1.250,50", "1250,5" ve "1250.50" okunur; okunamayan yazım için null döner. */
export const parseAmount = (text) => {
  const value = String(text ?? '').trim();
  if (WITH_COMMA.test(value)) return Number(value.replace(/\./g, '').replace(',', '.'));
  if (GROUPED.test(value)) return Number(value.replace(/\./g, ''));
  return PLAIN.test(value) ? Number(value) : null;
};

/** Tutar alanının ilk değeri: 1250.5 → "1.250,50"; parseAmount aynı sayıyı geri okur. */
export const amountText = (amount) =>
  amount.toLocaleString('tr-TR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

const toKurus = (amount) => (Number.isFinite(amount) && amount >= 0 ? Math.round(amount * 100) : NaN);

/**
 * Banka kesintisi ve yüzde oranı; kayan nokta artığı kalmasın diye kuruşla hesaplanır.
 * Tutarlardan biri okunamadıysa ya da yatan ile iade satışı aşıyorsa null döner.
 */
export const settlementPreview = (gross, net, refund) => {
  const grossKurus = toKurus(gross);
  const commission = grossKurus - toKurus(net) - toKurus(refund);
  if (!(grossKurus > 0) || !(commission >= 0)) return null;
  return { commission: commission / 100, rate: Math.round((commission / grossKurus) * 10000) / 100 };
};

/** Sayılan eksi olması gereken; kuruşla hesaplanır, eksikse negatiftir. */
export const cashDifference = (expected, counted) =>
  (Math.round(counted * 100) - Math.round(expected * 100)) / 100;

/** Kaydın tutarındaki sorun, yoksa boş metin. amount: parseAmount sonucu. */
export const amountProblem = (amount) =>
  amount > 0 ? '' : 'Tutarı 0’dan büyük bir sayı olarak yazın, örneğin 1.250,50.';
