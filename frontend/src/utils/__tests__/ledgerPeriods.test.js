import { PERIODS } from '../ledgerPeriods';

test.each([
  ['today', '2026-12-29', '2026-12-29', '2026-12-29'],
  ['week', '2026-03-03', '2026-02-25', '2026-03-03'],
  ['month', '2026-12-29', '2026-12-01', '2026-12-29'],
  ['lastMonth', '2026-01-15', '2025-12-01', '2025-12-31'],
  ['lastMonth', '2028-03-31', '2028-02-01', '2028-02-29'],
  ['year', '2026-12-29', '2026-01-01', '2026-12-29'],
])('%s dönemi, %s günü için', (name, today, from, to) => {
  expect(PERIODS[name].rangeOf(today)).toEqual({ from, to });
});
