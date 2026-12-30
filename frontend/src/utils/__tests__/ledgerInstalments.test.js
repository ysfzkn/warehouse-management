import { addMonths, splitInstalments } from '../ledgerInstalments';

describe('addMonths', () => {
  test.each([
    ['2026-12-30', 1, '2027-01-30'],
    ['2027-01-31', 1, '2027-02-28'],
    ['2028-01-31', 1, '2028-02-29'],
    ['2026-12-31', 0, '2026-12-31'],
    ['2026-10-31', 14, '2027-12-31'],
  ])('%s, %i ay sonra %s', (date, months, expected) => {
    expect(addMonths(date, months)).toBe(expected);
  });
});

describe('splitInstalments', () => {
  test('tam bölünen tutar eşit taksitlerdir', () => {
    expect(splitInstalments(10000, 2, '2027-01-30')).toEqual([
      { dueDate: '2027-01-30', amount: 5000 },
      { dueDate: '2027-02-28', amount: 5000 },
    ]);
  });

  test('artan kuruş son taksite eklenir, toplam kuruşu kuruşuna tutar', () => {
    const amounts = splitInstalments(100.01, 3, '2027-01-15').map(({ amount }) => amount);
    expect(amounts).toEqual([33.33, 33.33, 33.35]);
  });

  test('ayın 31’i kısa ayda son güne iner, sonraki ay 31’e döner', () => {
    expect(splitInstalments(400, 4, '2027-01-31').map(({ dueDate }) => dueDate)).toEqual([
      '2027-01-31',
      '2027-02-28',
      '2027-03-31',
      '2027-04-30',
    ]);
  });
});
