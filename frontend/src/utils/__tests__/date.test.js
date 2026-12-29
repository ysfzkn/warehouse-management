import { formatShortDayTr, isReversedRange, monthName, monthToDate, shiftIsoDate } from '../date';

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

test('içinde bulunulan ay, ayın ilk gününden bugüne kadardır', () => {
  expect(monthToDate('2027-01-01')).toEqual({ from: '2027-01-01', to: '2027-01-01' });
  expect(monthToDate('2026-12-28')).toEqual({ from: '2026-12-01', to: '2026-12-28' });
});

test.each([
  ['2026-12-01', '2026-12-28', 'Aralık'],
  ['2026-12-01', '2026-12-31', 'Aralık'],
  ['2026-02-01', '2026-02-28', 'Şubat'],
  ['2025-12-01', '2025-12-31', 'Aralık 2025'],
  ['2026-12-01', '2026-12-27', null],
  ['2026-12-02', '2026-12-28', null],
  ['2026-11-01', '2026-12-28', null],
])('%s – %s aralığının ay adı: %s', (from, to, expected) => {
  expect(monthName({ from, to }, '2026-12-28')).toBe(expected);
});
