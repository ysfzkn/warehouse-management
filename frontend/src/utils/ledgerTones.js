import { formatTRY } from './money';

/**
 * Rakamların rengi: satış mavi, giren para yeşil, çıkan para kırmızı. Kasalar ve bankalar arasında
 * yer değiştiren para (virman, aktarım, kasadan bankaya) ne giren ne çıkandır, renksiz kalır.
 */
export const SALE_TONE = 'gunluk-sale';
export const IN_TONE = 'gunluk-in';
export const OUT_TONE = 'gunluk-out';

const TONES = {
  SALE: SALE_TONE,
  INSTALMENT_COLLECTION: IN_TONE,
  CASH_IN: IN_TONE,
  BANK_IN: IN_TONE,
  BANK_SETTLEMENT: IN_TONE,
  COUNT_SURPLUS: IN_TONE,
  EXPENSE: OUT_TONE,
  CASH_OUT: OUT_TONE,
  BANK_OUT: OUT_TONE,
  COUNT_SHORTAGE: OUT_TONE,
};

/** Hareketin renk sınıfı; renksizse boş metin. */
export const toneOf = (type) => TONES[type] ?? '';

/** Para işletmeden çıkıyor mu; tutarı eksiyle yazılır. */
export const isOutgoing = (type) => TONES[type] === OUT_TONE;

/** Çıkan tutarın yazısı, eksiyle: 640 → "-₺640,00"; sıfır işaretsizdir. */
export const outgoingTRY = (amount) => formatTRY(amount > 0 ? -amount : 0);

/** Hareketin tutarı, listelerde yazıldığı gibi. */
export const signedTRY = ({ type, amount }) => (isOutgoing(type) ? outgoingTRY(amount) : formatTRY(amount));
