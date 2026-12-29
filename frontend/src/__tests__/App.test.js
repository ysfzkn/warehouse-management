import React from 'react';
import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import { AdminRoutes } from '../App';

jest.mock('axios', () => ({ __esModule: true, default: {} }));
jest.mock('../layouts/StoreLayout', () => () => null);
jest.mock('../layouts/AdminLayout', () => {
  const { Outlet } = require('react-router-dom');
  return () => <Outlet />;
});
jest.mock('../pages/gunluk/GunlukLayout', () => () => <p>Günlük ekranı</p>);
jest.mock('../pages/Stock', () => () => <p>Stok ekranı</p>);
jest.mock('../pages/Dashboard', () => () => <p>Panel ekranı</p>);
jest.mock('../pages/Login', () => () => <p>Giriş ekranı</p>);

const open = (path, role, authed = true) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <AdminRoutes authed={authed} role={role} />
    </MemoryRouter>
  );

// Yetkisiz sayfa kişiyi kendi ana sayfasına yollar; eskiden herkes /stock adresine gidiyordu.
test.each([
  ['/', 'FINANCE', 'Günlük ekranı'],
  ['/stock', 'FINANCE', 'Günlük ekranı'],
  ['/drivers', 'FINANCE', 'Günlük ekranı'],
  ['/admin/orders', 'FINANCE', 'Günlük ekranı'],
  ['/gunluk/bankalar', 'FINANCE', 'Günlük ekranı'],
  ['/', 'STOCK_IN', 'Stok ekranı'],
  ['/admin-settings', 'STOCK_OUT', 'Stok ekranı'],
  ['/gunluk', 'STOCK_IN', 'Günlük ekranı'],
  ['/', 'ADMIN', 'Panel ekranı'],
  ['/gunluk', 'ADMIN', 'Günlük ekranı'],
  ['/', 'BILINMEYEN', 'Giriş ekranı'],
  ['/gunluk', 'BILINMEYEN', 'Giriş ekranı'],
])('%s, %s: %s', async (path, role, text) => {
  open(path, role);
  expect(await screen.findByText(text)).toBeInTheDocument();
});

test('oturum yoksa /gunluk giriş ekranına gider', async () => {
  open('/gunluk', 'ADMIN', false);
  expect(await screen.findByText('Giriş ekranı')).toBeInTheDocument();
});
