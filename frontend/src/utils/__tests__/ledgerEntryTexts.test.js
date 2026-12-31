import { checkedText, entryTexts, placeText, TYPE_NAMES } from '../ledgerEntryTexts';
import { signedTRY, toneOf } from '../ledgerTones';

const NAMES = { register: 'Ana Kasa', counterRegister: 'Yeni Kasa', store: 'Merkez' };
const CARD = { method: 'CARD', bankName: 'Ziraat' };
const texts = (entry) => entryTexts({ amount: 10000, ...entry }, NAMES);

test.each([
  [{ type: 'SALE', method: 'CASH' }, ['Satış', 'Nakit, Ana Kasa']],
  [
    { type: 'SALE', ...CARD, customerName: 'Ali Kaya', description: 'Koltuk', expectedCommission: 200 },
    ['Ali Kaya', 'Koltuk · Kredi kartı, Ziraat · Merkez · Kesinti ₺200,00 · Net ₺9.800,00'],
  ],
  [{ type: 'SALE', ...CARD, expectedCommission: 0 }, ['Satış', 'Kredi kartı, Ziraat · Merkez']],
  [
    { type: 'SALE', method: 'INSTALMENT', bankName: null, customerName: 'Ali Kaya' },
    ['Ali Kaya', 'Taksitli · Merkez'],
  ],
  [
    { type: 'INSTALMENT_COLLECTION', method: 'CASH', planId: 7, customerName: 'Ali Kaya' },
    ['Ali Kaya', 'Taksit · Nakit, Ana Kasa'],
  ],
  [
    { type: 'INSTALMENT_COLLECTION', method: 'CASH', planId: null, customerName: 'Ali Kaya' },
    ['Ali Kaya', 'Tahsilat · Nakit, Ana Kasa'],
  ],
  [{ type: 'OPENING_INSTALMENT', customerName: 'Ali Kaya' }, ['Ali Kaya', 'Devreden taksit · Merkez']],
  [
    { type: 'BANK_TRANSFER', bankName: 'Ziraat', counterBankName: 'İş Bankası' },
    ['Ziraat → İş Bankası', 'Bankalar arası virman'],
  ],
  [
    { type: 'BANK_OUT', bankName: 'Ziraat', description: 'Kart borcu' },
    ['Kart borcu', 'Hesaptan çıktı, Ziraat · Merkez'],
  ],
  [
    { type: 'BANK_IN', bankName: 'Ziraat', description: 'Kira iadesi' },
    ['Kira iadesi', 'Hesaba geldi, Ziraat · Merkez'],
  ],
  [
    { type: 'EXPENSE', method: 'BANK', bankName: 'Ziraat', categoryName: 'Senet', description: 'Ocak' },
    ['Ocak', 'Senet · Bankadan ödenen, Ziraat · Merkez'],
  ],
  [
    { type: 'EXPENSE', method: 'TRANSFER', bankName: 'Ziraat', categoryName: 'Kira' },
    ['Kira', 'Havale, Ziraat · Merkez'],
  ],
  [{ type: 'SALE', method: 'TRANSFER', bankName: 'Ziraat' }, ['Satış', 'Havale, Ziraat · Merkez']],
])('%j', (entry, expected) => {
  expect(texts(entry)).toEqual(expected);
});

test('her türün başlığı çizilebilir', () => {
  Object.keys(TYPE_NAMES).forEach((type) =>
    expect(texts({ type, description: 'x', commission: 0, refundDeducted: 0 })).toHaveLength(2)
  );
});

test('parası gelmemiş devreden taksitin yeri yazılmaz', () => {
  expect(placeText({ type: 'OPENING_INSTALMENT', method: null, registerName: 'Ana Kasa' })).toBe('');
  expect(placeText({ type: 'SALE', method: 'INSTALMENT', registerName: 'Ana Kasa' })).toBe('Taksitli');
});

test('satış mavi, giren yeşil, çıkan kırmızı ve eksilidir; yer değiştiren para renksizdir', () => {
  const read = (type) => [toneOf(type), signedTRY({ type, amount: 5 })];
  expect(read('SALE')).toEqual(['gunluk-sale', '₺5,00']);
  expect(read('INSTALMENT_COLLECTION')).toEqual(['gunluk-in', '₺5,00']);
  expect(read('EXPENSE')).toEqual(['gunluk-out', '-₺5,00']);
  expect(read('BANK_OUT')).toEqual(['gunluk-out', '-₺5,00']);
  expect(read('BANK_TRANSFER')).toEqual(['', '₺5,00']);
  expect(signedTRY({ type: 'EXPENSE', amount: 0 })).toBe('₺0,00');
});

test.each([
  [9, 12, '12 kaydın 9’u kontrol edildi'],
  [6, 12, '12 kaydın 6’sı kontrol edildi'],
  [10, 12, '12 kaydın 10’u kontrol edildi'],
  [40, 90, '90 kaydın 40’ı kontrol edildi'],
  [100, 120, '120 kaydın 100’ü kontrol edildi'],
  [0, 12, '12 kaydın hiçbiri kontrol edilmedi'],
  [12, 12, '12 kaydın tümü kontrol edildi'],
  [1, 1, 'Günün tek kaydı kontrol edildi'],
])('%i / %i', (checked, total, expected) => {
  expect(checkedText(checked, total)).toBe(expected);
});
