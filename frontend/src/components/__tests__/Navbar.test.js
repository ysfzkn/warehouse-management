import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { Link, MemoryRouter, useLocation } from 'react-router-dom';
import axios from 'axios';
import Navbar from '../Navbar';
import { WorkspaceProvider } from '../WorkspaceContext';
import { ledgerApi } from '../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: { get: jest.fn(), post: jest.fn() } }));
jest.mock('../../utils/ledgerApi', () => ({ ledgerApi: { me: jest.fn() } }));

const streams = [];
class FakeEventSource {
  constructor(url) {
    this.listeners = {};
    streams.push(Object.assign(this, { url }));
  }
  addEventListener(name, fn) {
    this.listeners[name] = fn;
  }
  close() {}
}

const Address = () => <output data-testid="address">{useLocation().pathname}</output>;
const show = (role, path) => {
  localStorage.setItem('auth_role', role);
  localStorage.setItem('auth_token', 'jeton');
  render(
    <MemoryRouter initialEntries={[path]}>
      <WorkspaceProvider>
        <Navbar />
        <Address />
        <Link to="/gunluk">Günlük sayfasına dön</Link>
      </WorkspaceProvider>
    </MemoryRouter>
  );
  // Açılıştaki istekler ve bilet alışverişi bitsin.
  return act(async () => {
    await Promise.resolve();
  });
};
const switcher = () => screen.queryByRole('group', { name: 'Çalışma alanı' });
const requestedDomains = () => axios.get.mock.calls.map(([, options]) => options?.params?.domain);

beforeEach(() => {
  localStorage.clear();
  streams.length = 0;
  global.EventSource = FakeEventSource;
  axios.get.mockResolvedValue({ data: [] });
  axios.post.mockResolvedValue({ data: { ticket: 'bilet' } });
  ledgerApi.me.mockResolvedValue({ hasAccess: false });
});
afterEach(() => {
  delete global.EventSource;
});

test('Günlük Kullanıcısı depo bağlantılarını görmez ve canlı akışa bağlanmaz', async () => {
  await show('FINANCE', '/gunluk');
  expect(screen.queryByText('Stok Yönetimi')).not.toBeInTheDocument();
  expect(screen.queryByText('Şoförler ve Araçlar')).not.toBeInTheDocument();
  expect(screen.queryByText('Depo Yönetim Sistemi')).not.toBeInTheDocument();
  expect(switcher()).not.toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Günlük' })).toHaveAttribute('href', '/gunluk');
  expect(axios.post).not.toHaveBeenCalled();
  expect(axios.get).not.toHaveBeenCalled();
  expect(streams).toHaveLength(0);
});

test('yetkisiz stok kullanıcısı bugünkü menüsünü görür', async () => {
  await show('STOCK_IN', '/stock');
  expect(screen.getByRole('link', { name: 'Stok Yönetimi' })).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Şoförler ve Araçlar' })).toBeInTheDocument();
  expect(switcher()).not.toBeInTheDocument();
  expect(streams).toHaveLength(1);
});

test('yetkili stok kullanıcısı /gunluk adresini yenileyince üst menü Günlük alanına geçer', async () => {
  ledgerApi.me.mockResolvedValue({ hasAccess: true });
  await show('STOCK_IN', '/gunluk');
  await waitFor(() =>
    expect(screen.getByRole('button', { name: 'Günlük' })).toHaveAttribute('aria-pressed', 'true')
  );
  expect(screen.getByTestId('address')).toHaveTextContent('/gunluk');
  expect(screen.queryByRole('button', { name: 'E-Ticaret' })).not.toBeInTheDocument();
  expect(screen.queryByText('Stok Yönetimi')).not.toBeInTheDocument();
});

test('yönetici Günlük alanında bildirim istemez, diğer alanların sayaçları doğru kalır', async () => {
  localStorage.setItem('admin_workspace', 'WMS');
  await show('ADMIN', '/');
  axios.get.mockClear();

  fireEvent.click(screen.getByRole('button', { name: 'Günlük' }));
  expect(screen.getByTestId('address')).toHaveTextContent('/gunluk');
  await act(async () =>
    streams[0].listeners.update({ data: JSON.stringify({ unreadWms: 4, unreadEcom: 7 }) })
  );

  expect(requestedDomains()).toEqual([]);
  expect(screen.queryByRole('button', { name: /^Bildirimler/ })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Depo, 4 okunmamış bildirim' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'E-Ticaret, 7 okunmamış bildirim' })).toBeInTheDocument();

  await act(async () => void fireEvent.click(screen.getByRole('button', { name: /^E-Ticaret/ })));
  expect(requestedDomains()).toEqual(['ECOM']);
  expect(screen.getByRole('button', { name: /^Bildirimler/ })).toBeInTheDocument();
});

test('başka alanın kalabalık sayacı kısalır, tam sayı düğmenin adında ve ipucunda durur', async () => {
  await show('ADMIN', '/');
  await act(async () =>
    streams[0].listeners.update({ data: JSON.stringify({ unreadWms: 4, unreadEcom: 202 }) })
  );
  const ecom = screen.getByRole('button', { name: 'E-Ticaret, 202 okunmamış bildirim' });
  expect(ecom).toHaveAttribute('title', 'E-Ticaret Yönetimi (202 okunmamış bildirim)');
  expect(within(ecom).getByText('99+')).toBeInTheDocument();
  // Açık alanın sayısı zilde durur, düğmesinde yinelenmez.
  expect(screen.getByRole('button', { name: 'Depo' })).toHaveTextContent(/^Depo$/);
});

test('açık bildirim paneli Günlük alanına geçince kapanır', async () => {
  await show('ADMIN', '/');
  fireEvent.click(screen.getByRole('button', { name: /^Bildirimler/ }));
  expect(screen.getByRole('dialog', { name: 'Bildirimler' })).toBeInTheDocument();
  await act(async () => void fireEvent.click(screen.getByRole('link', { name: 'Günlük sayfasına dön' })));
  expect(screen.queryByRole('dialog', { name: 'Bildirimler' })).not.toBeInTheDocument();
  await act(async () => void fireEvent.click(screen.getByRole('button', { name: /^Depo/ })));
  expect(screen.queryByRole('dialog', { name: 'Bildirimler' })).not.toBeInTheDocument();
});

// Ortak sayfaların (katalog, ayarlar) Günlük menüsü yoktur; bildirim ve ürün menüsü kaybolmamalı.
test('son alanı Günlük olan yönetici ortak bir sayfayı açınca Depo alanına geçer', async () => {
  localStorage.setItem('admin_workspace', 'GUNLUK');
  await show('ADMIN', '/products');
  expect(screen.getByTestId('address')).toHaveTextContent('/products');
  expect(screen.getByRole('button', { name: 'Depo' })).toHaveAttribute('aria-pressed', 'true');
  expect(screen.getByRole('button', { name: /^Bildirimler/ })).toBeInTheDocument();
  expect(requestedDomains()).toContain('WMS');
});

test('ortak sayfa, seçili E-Ticaret alanını değiştirmez', async () => {
  localStorage.setItem('admin_workspace', 'ECOM');
  await show('ADMIN', '/products');
  expect(within(switcher()).getByRole('button', { name: 'E-Ticaret' })).toHaveAttribute(
    'aria-pressed',
    'true'
  );
});
