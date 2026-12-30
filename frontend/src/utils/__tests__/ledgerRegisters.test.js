import { lastRegister, rememberRegister, whyCannotAdd } from '../ledgerRegisters';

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
  ['2026-12-28', 'Bugünün kasaları kapandı.'],
  ['2026-12-27', 'Bu günün kasaları kapandı.'],
])('%s kapandıysa hangi günün kapandığı anlaşılır', (date, text) => {
  const registers = [{ id: 11, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }];
  const setup = { branches: [{ id: 1, name: 'Merkez', active: true, level: 'MANAGE', registers }] };
  const me = { admin: false, today: '2026-12-28' };
  expect(whyCannotAdd({ me, setup, date }).text).toBe(
    `${text} Kart, havale ve bankadan ödenen girebilirsiniz; nakit için önce günü açmak gerekir.`
  );
});
