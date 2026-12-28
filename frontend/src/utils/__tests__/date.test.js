import { shiftIsoDate } from '../date';

test.each([
  ['2026-12-31', 1, '2027-01-01'],
  ['2028-03-01', -1, '2028-02-29'],
  ['2026-03-29', 1, '2026-03-30'],
])('%s, %p gün → %s', (date, days, expected) => {
  expect(shiftIsoDate(date, days)).toBe(expected);
});
