import { netOf } from './ledgerCommission';
import { ALL_METHODS } from './ledgerMethods';
import { formatTRY } from './money';

/** Hareketlerin listelerde görünen yazıları. */

export const TYPE_NAMES = {
  SALE: 'Satış',
  INSTALMENT_COLLECTION: 'Tahsilat',
  EXPENSE: 'Gider',
  BANK_SETTLEMENT: 'Bankadan yatan',
  BANK_DEPOSIT: 'Kasadan bankaya',
  BANK_IN: 'Hesaba gelen para',
  BANK_OUT: 'Hesaptan ödeme',
  BANK_TRANSFER: 'Bankalar arası virman',
  CASH_IN: 'Kasaya para koyma',
  CASH_OUT: 'Kasadan para alma',
  REGISTER_TRANSFER: 'Kasalar arası aktarım',
  COUNT_SURPLUS: 'Kasa farkı, fazla',
  COUNT_SHORTAGE: 'Kasa farkı, eksik',
  OPENING_RECEIVABLE: 'Devreden banka alacağı',
  OPENING_INSTALMENT: 'Devreden taksit',
};

/** Taksit planı olmayan tahsilat. Görülmeyen planınkinde de planId boştur ama müşterisi de gelmez. */
export const isUnplanned = ({ type, planId, customerName }) =>
  type === 'INSTALMENT_COLLECTION' && !planId && !!customerName;

const joined = (...parts) => parts.filter(Boolean).join(' · ');

/** "Satış" ya da gider türüyle "Gider · Kira" */
export const typeText = ({ type, categoryName }) => joined(TYPE_NAMES[type], categoryName);

const paidWith = ({ method, bankName }, { register, store }) => {
  if (method === 'CASH') return `${ALL_METHODS.CASH}, ${register}`;
  // Taksitli satışta para henüz bir yere girmemiştir.
  return joined([ALL_METHODS[method], bankName].filter(Boolean).join(', '), store);
};

/** "Kesinti ₺200,00 · Net ₺9.800,00"; kesinti girilmemişse ya da sıfırsa boş. */
export const netText = (entry) =>
  entry.expectedCommission > 0
    ? `Kesinti ${formatTRY(entry.expectedCommission)} · Net ${formatTRY(netOf(entry))}`
    : '';

const NO_PLACE = ['REGISTER_TRANSFER', 'BANK_TRANSFER', 'OPENING_INSTALMENT'];

/** Paranın geçtiği yer, mağazası olmadan: "Nakit, Ana Kasa", "Ziraat Bankası". Aktarımın iki kasası
 * ve virmanın iki bankası başlığında yazar; onlarda ve parası gelmemiş devreden taksitte boştur. */
export const placeText = (entry) => {
  const { type, method, registerName, bankName } = entry;
  if (method) return paidWith(entry, { register: registerName });
  return NO_PLACE.includes(type) ? '' : (bankName ?? registerName);
};

const deductions = ({ commission, refundDeducted }) =>
  [
    `Banka kesintisi ${formatTRY(commission)}`,
    refundDeducted > 0 && `düşülen iade ${formatTRY(refundDeducted)}`,
  ]
    .filter(Boolean)
    .join(', ');

const TEXTS = {
  SALE: (entry, names) => [
    entry.customerName || entry.description || 'Satış',
    joined(entry.customerName && entry.description, paidWith(entry, names), netText(entry)),
  ],
  INSTALMENT_COLLECTION: (entry, names) => [
    entry.customerName || 'Taksit tahsilatı',
    joined(
      entry.customerName && (isUnplanned(entry) ? 'Tahsilat' : 'Taksit'),
      entry.description,
      paidWith(entry, names),
      netText(entry)
    ),
  ],
  OPENING_INSTALMENT: (entry, { store }) => [
    entry.customerName || 'Devreden taksit',
    joined('Devreden taksit', entry.description, store),
  ],
  EXPENSE: (entry, names) =>
    entry.description
      ? [entry.description, `${entry.categoryName} · ${paidWith(entry, names)}`]
      : [entry.categoryName, paidWith(entry, names)],
  BANK_DEPOSIT: (entry, { register }) => [
    `${register} → ${entry.bankName}`,
    joined(`Elden yatırılan nakit, ${entry.createdBy}`, entry.description),
  ],
  BANK_SETTLEMENT: (entry) => [`${entry.bankName} kart ödemesi`, deductions(entry)],
  BANK_IN: (entry, { store }) => [entry.description, joined(`Hesaba geldi, ${entry.bankName}`, store)],
  BANK_OUT: (entry, { store }) => [entry.description, joined(`Hesaptan çıktı, ${entry.bankName}`, store)],
  BANK_TRANSFER: (entry) => [
    `${entry.bankName} → ${entry.counterBankName}`,
    joined('Bankalar arası virman', entry.description),
  ],
  CASH_IN: (entry, { register }) => [entry.description, `Kasaya para konuldu, ${register}`],
  CASH_OUT: (entry, { register }) => [entry.description, `Kasadan para alındı, ${register}`],
  REGISTER_TRANSFER: (entry, { register, counterRegister }) => [
    `${register} → ${counterRegister}`,
    joined('Kasalar arası aktarım', entry.description),
  ],
  COUNT_SURPLUS: (_, { register }) => ['Kasa farkı', `Sayımda fazla çıktı, ${register}`],
  COUNT_SHORTAGE: (_, { register }) => ['Kasa farkı', `Sayımda eksik çıktı, ${register}`],
  OPENING_RECEIVABLE: (entry) => [
    entry.description || 'Devreden banka alacağı',
    `Devreden alacak, ${entry.bankName}`,
  ],
};

/** Türün [başlığı, alt satırı]. Başlık müşterinin adı, yoksa açıklama, o da yoksa türdür; kalanı alta iner.
 * names: { register, counterRegister } kasaların, gerekiyorsa mağazasıyla yazılan adları
 * (registerNames); store: kaydın ayrıca yazılacak mağazası. */
export const entryTexts = (entry, names) => TEXTS[entry.type](entry, names);

/** Giriş saati; kayıt sonradan başka bir güne girildiyse o günün saati değildir, gösterilmez. */
export const timeOf = ({ createdAt, date }) => (createdAt.startsWith(date) ? createdAt.slice(11, 16) : '');

/** Sayının okunuşuna uyan iyelik eki: 9'u, 6'sı, 40'ı, 100'ü. */
const partOf = (count) => {
  const ones = ['', 'i', 'si', 'ü', 'ü', 'i', 'sı', 'si', 'i', 'u'];
  const tens = ['', 'u', 'si', 'u', 'ı', 'si', 'ı', 'i', 'i', 'ı'];
  const hundreds = count % 1000 ? 'ü' : 'i';
  return `${count}’${ones[count % 10] || tens[Math.floor(count / 10) % 10] || hundreds}`;
};

/** "12 kaydın 9’u kontrol edildi" */
export const checkedText = (checked, total) => {
  if (checked <= 0)
    return total === 1 ? 'Günün tek kaydı kontrol edilmedi' : `${total} kaydın hiçbiri kontrol edilmedi`;
  if (checked < total) return `${total} kaydın ${partOf(checked)} kontrol edildi`;
  return total === 1 ? 'Günün tek kaydı kontrol edildi' : `${total} kaydın tümü kontrol edildi`;
};
