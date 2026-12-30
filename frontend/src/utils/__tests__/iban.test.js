import { cleanIban, formatIban, isIban } from '../iban';

const IBAN = 'TR330006100519786457841326'; // Bankacılık belgelerindeki örnek numara

test('boşluklu ve küçük harfli yazım temizlenir, dörderli gösterilir', () => {
  expect(cleanIban(' tr33 0006 1005 1978 6457 8413 26 ')).toBe(IBAN);
  expect(formatIban(IBAN)).toBe('TR33 0006 1005 1978 6457 8413 26');
  expect(cleanIban(null)).toBe('');
});

test('doğru IBAN kabul edilir', () => {
  expect(isIban(IBAN)).toBe(true);
  expect(isIban(formatIban(IBAN))).toBe(true);
});

test.each([
  ['tek hanesi yanlış', 'TR330006100519786457841327'],
  ['iki hanesi yer değiştirmiş', 'TR330006100519786457843126'],
  ['kısa', 'TR33000610051978645784132'],
  ['uzun', `${IBAN}0`],
  ['başka ülkenin', 'DE89370400440532013000'],
  ['harf karışmış', 'TR33000610051978645784132O'],
  ['boş', ''],
])('%s IBAN reddedilir', (_, text) => {
  expect(isIban(text)).toBe(false);
});
