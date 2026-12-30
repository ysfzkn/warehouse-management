import { commissionOf, netOf, rateOf } from '../ledgerCommission';

test.each([
  [10000, 1.99, 199],
  [10000, 2, 200],
  [0.1, 50, 0.05],
  [1234.56, 1.75, 21.6],
  [999.99, 0, 0],
])('%p tutarın yüzde %p kesintisi %p', (amount, rate, expected) => {
  expect(commissionOf(amount, rate)).toBe(expected);
});

test('kesintinin oranı iki ondalıktır, tutar yoksa sıfırdır', () => {
  expect(rateOf(10000, 199)).toBe(1.99);
  expect(rateOf(300, 10)).toBe(3.33);
  expect(rateOf(0, 0)).toBe(0);
});

test('hesaba geçecek kuruşla hesaplanır; kesinti girilmediyse tutarın kendisidir', () => {
  expect(netOf({ amount: 10000, expectedCommission: 200 })).toBe(9800);
  expect(netOf({ amount: 0.3, expectedCommission: 0.1 })).toBe(0.2); // kayan noktayla 0.19999999999999998
  expect(netOf({ amount: 750, expectedCommission: null })).toBe(750);
});
