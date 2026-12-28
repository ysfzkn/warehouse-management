import React from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { LedgerSetupProvider, useLedgerSetup } from '../useLedgerSetup';
import { ledgerApi } from '../../utils/ledgerApi';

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

beforeEach(() => {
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

test('geç gelen eski yanıt yenisinin üstüne yazmaz', async () => {
  let old;
  ledgerApi.me.mockReturnValueOnce(new Promise((resolve) => (old = resolve)));
  show();
  await act(async () => void (await ledger.reload()));
  await act(async () => old(onDay('2026-12-27')));
  expect(state()).toBe('2026-12-28');
});
