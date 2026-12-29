import React from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { LedgerSetupProvider, useLedgerSetup } from '../useLedgerSetup';
import { useWorkspace } from '../../components/WorkspaceContext';
import { ledgerApi } from '../../utils/ledgerApi';

jest.mock('../../components/WorkspaceContext', () => ({ useWorkspace: jest.fn() }));
jest.mock('../../utils/ledgerApi', () => ({
  ledgerApi: { me: jest.fn(), setup: jest.fn() },
  errorMessage: (err) => err.message,
}));

let ledger;
const Probe = () => {
  ledger = useLedgerSetup();
  return (
    <output data-testid="state">
      {[ledger.loading && 'yükleniyor', ledger.error, ledger.me?.today].filter(Boolean).join(' ')}
    </output>
  );
};
const show = () =>
  render(
    <LedgerSetupProvider>
      <Probe />
    </LedgerSetupProvider>
  );
const state = () => screen.getByTestId('state').textContent;
const onDay = (today) => ({ admin: false, hasAccess: true, levels: {}, today });
const focus = () => act(async () => void window.dispatchEvent(new Event('focus')));

const reportLedgerAccess = jest.fn();

beforeEach(() => {
  localStorage.clear();
  useWorkspace.mockReturnValue({ reportLedgerAccess });
  ledgerApi.me.mockResolvedValue(onDay('2026-12-28'));
  ledgerApi.setup.mockResolvedValue({ branches: [], banks: [], categories: [] });
});

test('kişi, tanımlar ve sunucunun bugünü birlikte gelir', async () => {
  show();
  expect(state()).toBe('yükleniyor');
  await waitFor(() => expect(state()).toBe('2026-12-28'));
  expect(ledger.setup.branches).toEqual([]);
});

// Gece yarısından sonra açık kalan ekran, sayfa yeniden öne gelince yeni günü öğrenmeli.
test('sayfa öne gelince bugün yenilenir, ekran yükleniyor durumuna düşmez', async () => {
  show();
  await waitFor(() => expect(state()).toBe('2026-12-28'));
  let answer;
  ledgerApi.me.mockReturnValue(new Promise((resolve) => (answer = resolve)));
  await focus();
  expect(state()).toBe('2026-12-28');
  await act(async () => answer(onDay('2026-12-29')));
  expect(state()).toBe('2026-12-29');
});

test('arka plandaki yenileme başarısız olursa eldeki veri kalır', async () => {
  show();
  await waitFor(() => expect(state()).toBe('2026-12-28'));
  ledgerApi.me.mockRejectedValue(new Error('Ağ yok'));
  await focus();
  expect(state()).toBe('2026-12-28');
  let result;
  await act(async () => {
    result = await ledger.reload();
  });
  expect(result).toBeNull();
});

test('ilk yükleme hatası görünür, yeniden deneyince düzelir', async () => {
  ledgerApi.setup.mockRejectedValueOnce(new Error('Sunucu hatası'));
  show();
  await waitFor(() => expect(state()).toBe('Sunucu hatası'));
  let result;
  await act(async () => {
    result = await ledger.reload();
  });
  expect(state()).toBe('2026-12-28');
  expect(result.me.today).toBe('2026-12-28');
});

// Ters vekil, sunucu yerine 200 koduyla bir HTML sayfası döndürebilir.
describe('beklenen nesne gelmezse', () => {
  const PAGE = '<!doctype html><html></html>';
  const PROBLEM = 'Sunucudan beklenmeyen bir yanıt geldi. Biraz sonra yeniden deneyin.';

  test.each([
    ['me', PAGE],
    ['me', {}],
    ['setup', PAGE],
    ['setup', null],
  ])('%s yanıtı %p yükleme hatası sayılır, yeniden denenir', async (name, answer) => {
    ledgerApi[name].mockResolvedValueOnce(answer);
    show();
    await waitFor(() => expect(state()).toBe(PROBLEM));
    expect(reportLedgerAccess).not.toHaveBeenCalled();
    await act(async () => void (await ledger.reload()));
    expect(state()).toBe('2026-12-28');
  });

  test('arka plandaki yenilemede eldeki veri kalır', async () => {
    show();
    await waitFor(() => expect(state()).toBe('2026-12-28'));
    ledgerApi.me.mockResolvedValue(PAGE);
    await focus();
    expect(state()).toBe('2026-12-28');
  });
});

test('geç gelen eski yanıt yenisinin üstüne yazmaz', async () => {
  let old;
  ledgerApi.me.mockReturnValueOnce(new Promise((resolve) => (old = resolve)));
  show();
  await act(async () => void (await ledger.reload()));
  await act(async () => old(onDay('2026-12-27')));
  expect(state()).toBe('2026-12-28');
});

test('üst menü, alınan yanıttan kişinin Günlük yetkisini öğrenir', async () => {
  ledgerApi.me.mockRejectedValueOnce(new Error('Ağ yok'));
  show();
  await waitFor(() => expect(state()).toBe('Ağ yok'));
  expect(reportLedgerAccess).not.toHaveBeenCalled();
  await act(async () => void (await ledger.reload()));
  expect(reportLedgerAccess).toHaveBeenCalledWith(true);
});

describe('oturumdaki kişi değişince', () => {
  const signIn = (user, token = `${user} jetonu`) => {
    localStorage.setItem('auth_token', token);
    localStorage.setItem('auth_user', user);
  };
  const fromOtherTab = (key) =>
    act(async () => void window.dispatchEvent(new StorageEvent('storage', { key })));
  const openAsAyse = async () => {
    signIn('ayse');
    show();
    await waitFor(() => expect(state()).toBe('2026-12-28'));
  };

  test('öncekinin verisi hemen kalkar, yenisininki yüklenir', async () => {
    await openAsAyse();
    let answer;
    ledgerApi.me.mockReturnValue(new Promise((resolve) => (answer = resolve)));
    signIn('mehmet');
    await fromOtherTab('auth_user');
    expect(state()).toBe('yükleniyor');
    expect(ledger.setup).toBeNull();
    await act(async () => answer(onDay('2026-12-29')));
    expect(state()).toBe('2026-12-29');
  });

  test('yeni kişinin verisi alınamazsa eskininki geri gelmez', async () => {
    await openAsAyse();
    ledgerApi.me.mockRejectedValue(new Error('Ağ yok'));
    signIn('mehmet');
    await act(async () => void window.dispatchEvent(new Event('auth-changed')));
    expect(state()).toBe('Ağ yok');
    expect(ledger.me).toBeNull();
  });

  test('öncekinin geç gelen yanıtı kullanılmaz', async () => {
    await openAsAyse();
    let old;
    ledgerApi.me.mockReturnValueOnce(new Promise((resolve) => (old = resolve)));
    let result;
    act(() => void ledger.reload().then((fresh) => (result = fresh)));
    ledgerApi.me.mockReturnValue(new Promise(() => {}));
    reportLedgerAccess.mockClear();
    signIn('mehmet');
    await fromOtherTab('auth_user');
    await act(async () => old(onDay('2026-12-27')));
    expect(state()).toBe('yükleniyor');
    expect(result).toBeNull();
    expect(reportLedgerAccess).not.toHaveBeenCalled();
  });

  test('aynı kişi yeniden giriş yaptıysa veri yerinde kalır', async () => {
    await openAsAyse();
    ledgerApi.me.mockRejectedValue(new Error('Ağ yok'));
    signIn('ayse', 'yeni jeton');
    await fromOtherTab('auth_token');
    expect(state()).toBe('2026-12-28');
  });

  test('çıkış yapıldıysa veri kalkar, yeni istek gitmez', async () => {
    await openAsAyse();
    ledgerApi.me.mockClear();
    localStorage.clear();
    await fromOtherTab(null);
    expect(ledger.me).toBeNull();
    expect(ledgerApi.me).not.toHaveBeenCalled();
  });
});
