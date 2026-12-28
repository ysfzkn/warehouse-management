import { amountText, cashDifference, parseAmount, settlementPreview } from '../ledgerAmount';

// Yanlış okunan tutar hiçbir uyarı vermeden deftere geçer. Belirsiz yazım tahmin edilmez, reddedilir.
describe('parseAmount', () => {
  test.each([
    ['1.250,50', 1250.5],
    ['1250,5', 1250.5],
    ['1250.50', 1250.5],
    ['1.250', 1250],
    ['1.250.000', 1250000],
    ['1.250.000,75', 1250000.75],
    ['0,01', 0.01],
    ['0', 0],
    [' 45 ', 45],
    ['', null],
    ['abc', null],
    ['-5', null],
    ['1,2,3', null],
    ['1.25.0', null],
    ['10,005', null],
    ['1.25,50', null],
    ['12.50,00', null],
    ['1250.500', null],
    ['0.500', null],
    ['12,', null],
    ['1 250', null],
    [null, null],
    [undefined, null],
  ])('%s -> %s', (text, expected) => expect(parseAmount(text)).toBe(expected));
});

test.each([
  [0, '0,00'],
  [1250.5, '1.250,50'],
  [1250000, '1.250.000,00'],
])('alanın ilk değeri %s için %s, aynı sayı geri okunur', (amount, text) => {
  expect(amountText(amount)).toBe(text);
  expect(parseAmount(text)).toBe(amount);
});

describe('settlementPreview', () => {
  test('kesinti ve oranı', () =>
    expect(settlementPreview(10000, 9800, 0)).toEqual({ commission: 200, rate: 2 }));
  test('kuruşlar kayan nokta artığı bırakmaz', () =>
    expect(settlementPreview(38650.5, 38000, 0)).toEqual({ commission: 650.5, rate: 1.68 }));
  test('düşülen iade kesintiden ayrılır', () =>
    expect(settlementPreview(1000, 700.1, 279.9)).toEqual({ commission: 20, rate: 2 }));
  test('hesaba geçen sıfır olabilir', () =>
    expect(settlementPreview(100, 0, 100)).toEqual({ commission: 0, rate: 0 }));
  test('yatan satıştan fazlaysa null', () => expect(settlementPreview(100, 101, 0)).toBeNull());
  test('yatan ile iade birlikte satışı aşarsa null', () =>
    expect(settlementPreview(100, 90, 10.01)).toBeNull());
  test('okunamayan tutar ya da seçimsiz satış null', () => {
    expect(settlementPreview(100, null, 0)).toBeNull();
    expect(settlementPreview(100, 90, null)).toBeNull();
    expect(settlementPreview(0, 0, 0)).toBeNull();
  });
});

describe('cashDifference', () => {
  test.each([
    [7960, 7000, -960],
    [0.3, 0.1 + 0.2, 0],
    [100, 100.1, 0.1],
  ])('olması gereken %p, sayılan %p → %p', (expected, counted, difference) => {
    expect(cashDifference(expected, counted)).toBe(difference);
  });
});
