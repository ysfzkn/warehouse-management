import React from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { WorkspaceProvider, domainForPath, useWorkspace } from '../WorkspaceContext';
import { ledgerApi } from '../../utils/ledgerApi';

jest.mock('../../utils/ledgerApi', () => ({ ledgerApi: { me: jest.fn() } }));

const Probe = () => {
  const { workspace, setWorkspace, available, canLedger, isGunluk, reportLedgerAccess } = useWorkspace();
  return (
    <>
      <output data-testid="state">
        {workspace} [{available.join(',')}] {canLedger ? 'yetkili' : 'yetkisiz'} {isGunluk ? 'günlükte' : ''}
      </output>
      <button onClick={() => setWorkspace('GUNLUK')}>Günlük</button>
      <button onClick={() => reportLedgerAccess(true)}>Günlük açıldı</button>
      <button onClick={() => reportLedgerAccess(false)}>Yetki kalkmış</button>
    </>
  );
};

const signIn = (role, token = 'jeton') => {
  localStorage.setItem('auth_role', role);
  localStorage.setItem('auth_token', token);
};
const show = () =>
  render(
    <WorkspaceProvider>
      <Probe />
    </WorkspaceProvider>
  );
const state = () => screen.getByTestId('state').textContent.trim();
const press = (name) => act(() => screen.getByRole('button', { name }).click());
const fromOtherTab = (key) =>
  act(async () => void window.dispatchEvent(new StorageEvent('storage', { key })));
const deferred = () => {
  const d = {};
  d.promise = new Promise((resolve, reject) => Object.assign(d, { resolve, reject }));
  return d;
};

beforeEach(() => {
  localStorage.clear();
  ledgerApi.me.mockResolvedValue({ hasAccess: false });
});

test('FINANCE yalnızca Günlük alanını görür', () => {
  signIn('FINANCE');
  localStorage.setItem('admin_workspace', 'WMS');
  show();
  expect(state()).toBe('GUNLUK [GUNLUK] yetkili günlükte');
  expect(ledgerApi.me).not.toHaveBeenCalled();
});

test('ADMIN üç alanı görür ve son seçtiği alanda açılır', () => {
  signIn('ADMIN');
  localStorage.setItem('admin_workspace', 'ECOM');
  show();
  expect(state()).toBe('ECOM [WMS,ECOM,GUNLUK] yetkili');
  expect(ledgerApi.me).not.toHaveBeenCalled();
});

test('Günlük yetkisi olan STOCK_IN iki alan arasında geçer', async () => {
  signIn('STOCK_IN');
  ledgerApi.me.mockResolvedValue({ hasAccess: true });
  show();
  await waitFor(() => expect(state()).toBe('WMS [WMS,GUNLUK] yetkili'));
  act(() => screen.getByRole('button', { name: 'Günlük' }).click());
  expect(state()).toBe('GUNLUK [WMS,GUNLUK] yetkili günlükte');
  expect(localStorage.getItem('admin_workspace')).toBe('GUNLUK');
});

test('yetkisi olmayan STOCK_IN Depo alanında kalır', async () => {
  signIn('STOCK_IN');
  localStorage.setItem('admin_workspace', 'GUNLUK');
  show();
  await waitFor(() => expect(state()).toBe('WMS [WMS] yetkisiz'));
});

test('/me yanıt vermezse stok kullanıcısı Depo alanını kaybetmez', async () => {
  signIn('STOCK_OUT');
  localStorage.setItem('admin_workspace', 'GUNLUK');
  ledgerApi.me.mockRejectedValue(new Error('500'));
  show();
  await waitFor(() => expect(state()).toBe('WMS [WMS] yetkisiz'));
});

test('yenilemede /me beklenirken Günlük alanı bırakılmaz', async () => {
  signIn('STOCK_IN');
  localStorage.setItem('admin_workspace', 'GUNLUK');
  const answer = deferred();
  ledgerApi.me.mockReturnValue(answer.promise);
  show();
  expect(state()).toBe('GUNLUK [WMS] yetkisiz günlükte');
  await act(async () => answer.resolve({ hasAccess: true }));
  expect(state()).toBe('GUNLUK [WMS,GUNLUK] yetkili günlükte');
});

test('aynı rolde başka biri girince önceki kişinin yetkisi kalmaz', async () => {
  signIn('STOCK_IN', 'ayse');
  ledgerApi.me.mockResolvedValue({ hasAccess: true });
  show();
  await waitFor(() => expect(state()).toContain(' yetkili'));

  const answer = deferred();
  ledgerApi.me.mockReturnValue(answer.promise);
  signIn('STOCK_IN', 'mehmet');
  act(() => void window.dispatchEvent(new Event('auth-changed')));
  expect(state()).toContain('yetkisiz');
  await act(async () => answer.resolve({ hasAccess: false }));
  expect(state()).toBe('WMS [WMS] yetkisiz');
});

test('önceki oturumun geç gelen yanıtı yok sayılır', async () => {
  signIn('STOCK_IN', 'ayse');
  const old = deferred();
  ledgerApi.me.mockReturnValueOnce(old.promise);
  show();
  signIn('STOCK_IN', 'mehmet');
  await fromOtherTab('auth_token');
  await act(async () => old.resolve({ hasAccess: true }));
  expect(ledgerApi.me).toHaveBeenCalledTimes(2);
  expect(state()).toBe('WMS [WMS] yetkisiz');
});

test('başka sekmenin oturumla ilgisiz kaydı yetkiyi yeniden sordurmaz', async () => {
  signIn('STOCK_IN');
  ledgerApi.me.mockResolvedValue({ hasAccess: true });
  show();
  await waitFor(() => expect(state()).toBe('WMS [WMS,GUNLUK] yetkili'));
  await fromOtherTab('cezeri_chat_v2:ayse|STOCK_IN');
  expect(ledgerApi.me).toHaveBeenCalledTimes(1);
  expect(state()).toBe('WMS [WMS,GUNLUK] yetkili');
});

// Anahtarı null olan olay localStorage.clear() demektir.
test.each(['auth_token', 'auth_role', 'auth_user', null])(
  'başka sekmede %s değişince yetki yeniden sorulur',
  async (key) => {
    signIn('STOCK_IN');
    show();
    await waitFor(() => expect(state()).toBe('WMS [WMS] yetkisiz'));
    await fromOtherTab(key);
    expect(ledgerApi.me).toHaveBeenCalledTimes(2);
  }
);

describe('/me bir kez yanıt vermediyse', () => {
  const failOnce = async () => {
    signIn('STOCK_IN');
    localStorage.setItem('admin_workspace', 'GUNLUK');
    ledgerApi.me.mockRejectedValueOnce(new Error('Ağ yok'));
    show();
    await waitFor(() => expect(state()).toBe('WMS [WMS] yetkisiz'));
    // Yazı efektlerden önce görünür; kayıtlı seçim bırakıldıysa odak dinleyicisi de takılmıştır.
    await waitFor(() => expect(localStorage.getItem('admin_workspace')).toBe('WMS'));
  };
  const focus = () => act(async () => void window.dispatchEvent(new Event('focus')));

  test('sayfa öne gelince bir kez daha sorulur', async () => {
    await failOnce();
    ledgerApi.me.mockResolvedValue({ hasAccess: true });
    await focus();
    expect(state()).toBe('WMS [WMS,GUNLUK] yetkili');
    await focus();
    expect(ledgerApi.me).toHaveBeenCalledTimes(2);
  });

  test('Günlük ekranı açılabildiyse yetki ondan öğrenilir', async () => {
    await failOnce();
    press('Günlük açıldı');
    expect(state()).toBe('WMS [WMS,GUNLUK] yetkili');
    expect(ledgerApi.me).toHaveBeenCalledTimes(1);
  });
});

test('açık yanıt almış yetkisiz kişi için sayfa öne geldikçe yeniden sorulmaz', async () => {
  signIn('STOCK_IN');
  show();
  await waitFor(() => expect(state()).toBe('WMS [WMS] yetkisiz'));
  await act(async () => void window.dispatchEvent(new Event('focus')));
  expect(ledgerApi.me).toHaveBeenCalledTimes(1);
});

test('yetki olmadığı anlaşılınca kayıtlı seçim de bırakılır, sonraki soruda çubuk Günlük olmaz', async () => {
  signIn('STOCK_IN');
  localStorage.setItem('admin_workspace', 'GUNLUK');
  show();
  await waitFor(() => expect(state()).toBe('WMS [WMS] yetkisiz'));
  await waitFor(() => expect(localStorage.getItem('admin_workspace')).toBe('WMS'));

  ledgerApi.me.mockReturnValue(deferred().promise);
  await fromOtherTab('auth_token');
  expect(state()).toBe('WMS [WMS] yetkisiz');
});

test('Günlük ekranı yetkinin kalktığını görürse Depo alanına dönülür', async () => {
  signIn('STOCK_IN');
  localStorage.setItem('admin_workspace', 'GUNLUK');
  ledgerApi.me.mockResolvedValue({ hasAccess: true });
  show();
  await waitFor(() => expect(state()).toBe('GUNLUK [WMS,GUNLUK] yetkili günlükte'));
  press('Yetki kalkmış');
  expect(state()).toBe('WMS [WMS] yetkisiz');
});

test('yöneticinin yetkisi Günlük ekranının bildirdiğine bağlı değildir', () => {
  signIn('ADMIN');
  localStorage.setItem('admin_workspace', 'GUNLUK');
  show();
  press('Yetki kalkmış');
  expect(state()).toBe('GUNLUK [WMS,ECOM,GUNLUK] yetkili günlükte');
});

test('oturum yokken yetki sorulmaz', () => {
  localStorage.setItem('auth_role', 'STOCK_IN');
  show();
  expect(ledgerApi.me).not.toHaveBeenCalled();
});

test.each([
  ['/gunluk', 'GUNLUK'],
  ['/gunluk/bankalar', 'GUNLUK'],
  ['/stock', 'WMS'],
  ['/admin/orders', 'ECOM'],
  ['/admin-settings', null],
])('%s adresinin alanı %s', (path, domain) => expect(domainForPath(path)).toBe(domain));
