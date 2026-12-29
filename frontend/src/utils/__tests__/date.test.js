import { formatShortDayTr, isReversedRange, shiftIsoDate } from '../date';

test.each([
  ['2026-12-31', 1, '2027-01-01'],
  ['2028-03-01', -1, '2028-02-29'],
  ['2026-03-29', 1, '2026-03-30'],
])('%s, %p gün → %s', (date, days, expected) => {
  expect(shiftIsoDate(date, days)).toBe(expected);
});

test('kısa gün, yılı yalnızca başka yılda yazar', () => {
  expect(formatShortDayTr('2026-12-25', '2026-12-28')).toBe('25 Ara');
  expect(formatShortDayTr('2025-12-25', '2026-01-03')).toBe('25 Ara 2025');
});

test('aralığın boş ucu ters sayılmaz', () => {
  expect(isReversedRange({ from: '2026-12-02', to: '2026-12-01' })).toBe(true);
  expect(isReversedRange({ from: '2026-12-01', to: '2026-12-01' })).toBe(false);
  expect(isReversedRange({ from: '2026-12-01', to: '' })).toBe(false);
});
