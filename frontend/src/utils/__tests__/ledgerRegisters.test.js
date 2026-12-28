import { lastRegister, rememberRegister } from '../ledgerRegisters';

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
