import { lastRegister, rememberRegister } from '../ledgerRegisters';
import { shiftIsoDate } from '../date';

test('hatırlanan kasa kişiye özeldir; engellenmiş depo hata vermez', () => {
  localStorage.setItem('auth_user', 'ayse');
  rememberRegister('12');
  expect(lastRegister()).toBe('12');
  localStorage.setItem('auth_user', 'mehmet');
  expect(lastRegister()).toBeNull();

  const blocked = jest.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
    throw new Error('SecurityError');
  });
  expect(lastRegister()).toBeNull();
  expect(() => rememberRegister('12')).not.toThrow();
  blocked.mockRestore();
});

test.each([
  ['2026-12-31', 1, '2027-01-01'],
  ['2028-03-01', -1, '2028-02-29'],
  ['2026-03-29', 1, '2026-03-30'],
])('%s, %p gün → %s', (date, days, expected) => {
  expect(shiftIsoDate(date, days)).toBe(expected);
});
