import { METHODS } from './ledgerMethods';
import { formatTRY } from './money';

/** Hareketlerin listelerde görünen yazıları. */

export const TYPE_NAMES = {
  SALE: 'Satış',
  EXPENSE: 'Gider',
  BANK_SETTLEMENT: 'Bankadan yatan',
  BANK_DEPOSIT: 'Kasadan bankaya',
  CASH_IN: 'Kasaya para koyma',
  CASH_OUT: 'Kasadan para alma',
  REGISTER_TRANSFER: 'Kasalar arası aktarım',
  COUNT_SURPLUS: 'Kasa farkı, fazla',
  COUNT_SHORTAGE: 'Kasa farkı, eksik',
  OPENING_RECEIVABLE: 'Devreden banka alacağı',
};

/** "Satış" ya da gider türüyle "Gider · Kira" */
export const typeText = ({ type, categoryName }) =>
  [TYPE_NAMES[type], categoryName].filter(Boolean).join(' · ');

const paidWith = ({ method, bankName }, { register, store }) =>
  method === 'CASH'
    ? `${METHODS.CASH}, ${register}`
    : [`${METHODS[method]}, ${bankName}`, store].filter(Boolean).join(' · ');

/** Paranın geçtiği yer, mağazası olmadan: "Nakit, Ana Kasa", "Ziraat Bankası". Aktarımın iki kasası
 * başlığında yazar, burada boştur. */
export const placeText = (entry) => {
  const { type, method, registerName, bankName } = entry;
  if (method) return paidWith(entry, { register: registerName });
  return type === 'REGISTER_TRANSFER' ? '' : (bankName ?? registerName);
};

const deductions = ({ commission, refundDeducted }) =>
  [
    `Banka kesintisi ${formatTRY(commission)}`,
    refundDeducted > 0 && `düşülen iade ${formatTRY(refundDeducted)}`,
  ]
    .filter(Boolean)
    .join(', ');

const TEXTS = {
  SALE: (entry, names) => [entry.description || 'Satış', paidWith(entry, names)],
  EXPENSE: (entry, names) =>
    entry.description
      ? [entry.description, `${entry.categoryName} · ${paidWith(entry, names)}`]
      : [entry.categoryName, paidWith(entry, names)],
  BANK_DEPOSIT: (entry, { register }) => [
    `${register} → ${entry.bankName}`,
    [`Elden yatırılan nakit, ${entry.createdBy}`, entry.description].filter(Boolean).join(' · '),
  ],
  BANK_SETTLEMENT: (entry) => [`${entry.bankName} kart ödemesi`, deductions(entry)],
  CASH_IN: (entry, { register }) => [entry.description, `Kasaya para konuldu, ${register}`],
  CASH_OUT: (entry, { register }) => [entry.description, `Kasadan para alındı, ${register}`],
  REGISTER_TRANSFER: (entry, { register, counterRegister }) => [
    `${register} → ${counterRegister}`,
    ['Kasalar arası aktarım', entry.description].filter(Boolean).join(' · '),
  ],
  COUNT_SURPLUS: (_, { register }) => ['Kasa farkı', `Sayımda fazla çıktı, ${register}`],
  COUNT_SHORTAGE: (_, { register }) => ['Kasa farkı', `Sayımda eksik çıktı, ${register}`],
  OPENING_RECEIVABLE: (entry) => [
    entry.description || 'Devreden banka alacağı',
    `Devreden alacak, ${entry.bankName}`,
  ],
};

/** Türün [başlığı, alt satırı]. Açıklaması olan kayıtta başlık açıklamadır, tür alta iner.
 * names: { register, counterRegister } kasaların, gerekiyorsa mağazasıyla yazılan adları
 * (registerNames); store: kaydın ayrıca yazılacak mağazası. */
export const entryTexts = (entry, names) => TEXTS[entry.type](entry, names);

/** Giriş saati; kayıt sonradan başka bir güne girildiyse o günün saati değildir, gösterilmez. */
export const timeOf = ({ createdAt, date }) => (createdAt.startsWith(date) ? createdAt.slice(11, 16) : '');
