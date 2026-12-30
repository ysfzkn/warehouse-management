import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import { GUNLUK_PAGES } from '../gunlukPages';
import { useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('../../../utils/ledgerApi', () => ({
  ledgerApi: { me: jest.fn(), setup: jest.fn() },
  errorMessage: (err) => err.message,
}));

const Address = () => <p data-testid="address">{useLocation().pathname}</p>;
const Today = () => <h1>Bugün {useLedgerSetup().me.today}</h1>;
const PAGES = GUNLUK_PAGES.map((page) => ({
  ...page,
  Page: page.path === '/gunluk' ? Today : () => <h1>{page.label} sayfası</h1>,
}));

const show = (path = '/gunluk', pages = PAGES) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <GunlukLayout pages={pages} />
      <Address />
    </MemoryRouter>
  );
const as = (me) =>
  ledgerApi.me.mockResolvedValue({ admin: false, hasAccess: true, levels: {}, today: '2026-12-28', ...me });
const menu = async () =>
  (await screen.findAllByRole('link')).map((a) => `${a.textContent.trim()} ${a.getAttribute('href')}`);

const COMMON = [
  'Bugün /gunluk',
  'Taksitler /gunluk/taksitler',
  'Bankalar /gunluk/bankalar',
  'Giderler /gunluk/giderler',
  'Tüm hareketler /gunluk/hareketler',
];
const AUDIT = 'İşlem kayıtları /gunluk/kayitlar';
const SETUP = 'Mağazalar ve yetkiler /gunluk/magazalar';

beforeEach(() => {
  as({ levels: { 3: 'RECORD' } });
  ledgerApi.setup.mockResolvedValue({ branches: [], banks: [], categories: [] });
});

test.each([
  ['yönetici', { admin: true }, [...COMMON, AUDIT, SETUP]],
  ['bir mağazayı yöneten', { levels: { 3: 'VIEW', 4: 'MANAGE' } }, [...COMMON, AUDIT, SETUP]],
  ['yalnızca kayıt giren', { levels: { 3: 'RECORD' } }, COMMON],
])('%s kişinin alt menüsü', async (_, me, expected) => {
  as(me);
  show();
  expect(await menu()).toEqual(expected);
});

test('açık sayfa menüde işaretlenir ve sunucunun gününü okur', async () => {
  show();
  expect(await screen.findByRole('heading', { name: 'Bugün 2026-12-28' })).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Bugün' })).toHaveAttribute('aria-current', 'page');
  fireEvent.click(screen.getByRole('link', { name: 'Giderler' }));
  expect(screen.getByRole('heading', { name: 'Giderler sayfası' })).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Bugün' })).not.toHaveAttribute('aria-current');
});

// Dar ekranda son sekmeler şeridin dışında kalır.
test('açık sayfanın sekmesi, açılışta ve sayfa değişince şeridin ortasına kaydırılır', async () => {
  const lefts = { Bugün: 0, 'Tüm hareketler': 400 };
  const rects = jest.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function () {
    if (this.tagName === 'NAV') return { left: 0, width: 360 };
    const { scrollLeft } = screen.getByRole('navigation');
    return { left: (lefts[this.textContent] ?? 0) - scrollLeft, width: 120 };
  });
  const scrollPage = jest.spyOn(window, 'scrollTo').mockImplementation(() => {});
  show('/gunluk/hareketler');
  const nav = await screen.findByRole('navigation');
  await waitFor(() => expect(nav.scrollLeft).toBe(280));
  fireEvent.click(screen.getByRole('link', { name: 'Bugün' }));
  expect(nav.scrollLeft).toBeLessThanOrEqual(0);
  expect(scrollPage).not.toHaveBeenCalled();
  rects.mockRestore();
  scrollPage.mockRestore();
});

test('/me nesne yerine sayfa döndürürse yetki yok denmez, yeniden denenir', async () => {
  ledgerApi.me.mockResolvedValueOnce('<!doctype html><html></html>');
  show();
  expect(await screen.findByRole('alert')).toHaveTextContent('Günlük açılamadı');
  expect(screen.queryByText('Mağaza yetkiniz yok')).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /Tekrar Dene/ }));
  expect(await screen.findByRole('heading', { name: 'Bugün 2026-12-28' })).toBeInTheDocument();
});

test('yetkisi yetmeyen ya da olmayan alt sayfa Bugün ekranına döner', async () => {
  show('/gunluk/magazalar');
  expect(await screen.findByRole('heading', { name: 'Bugün 2026-12-28' })).toBeInTheDocument();
  expect(screen.getByTestId('address')).toHaveTextContent(/^\/gunluk$/);
});

test('menüdeki her adresin sayfası vardır', () => {
  expect(GUNLUK_PAGES.filter(({ Page }) => !Page)).toEqual([]);
});

test('sayfası henüz yazılmamış ekran menüde yer almaz', async () => {
  show(
    '/gunluk',
    PAGES.map((page) => (page.path === '/gunluk/giderler' ? page : { ...page, Page: undefined }))
  );
  expect(await menu()).toEqual(['Giderler /gunluk/giderler']);
  // Yönlendirme menü çizildikten sonra, bir efektle yapılır.
  await waitFor(() => expect(screen.getByTestId('address')).toHaveTextContent('/gunluk/giderler'));
});

test('hiç yetkisi olmayana ne yapacağı söylenir', async () => {
  as({ hasAccess: false });
  show();
  expect(
    await screen.findByText('Size henüz bir mağaza yetkisi verilmemiş. Yöneticinizden isteyin.')
  ).toBeInTheDocument();
  expect(screen.queryByRole('navigation')).not.toBeInTheDocument();
});

test('mağazası olmayan yönetici yetkisiz sayılmaz', async () => {
  as({ admin: true, hasAccess: false });
  show();
  expect(await screen.findByRole('navigation', { name: 'Günlük menüsü' })).toBeInTheDocument();
});

test('yükleme ve hata hâlleri ayrıdır, yeniden denenebilir', async () => {
  ledgerApi.me.mockRejectedValueOnce(new Error('Sunucu yanıt vermedi.'));
  show();
  expect(screen.getByRole('status')).toHaveTextContent('Yükleniyor');
  expect(await screen.findByRole('alert')).toHaveTextContent('Sunucu yanıt vermedi.');
  fireEvent.click(screen.getByRole('button', { name: /Tekrar Dene/ }));
  expect(await screen.findByRole('heading', { name: 'Bugün 2026-12-28' })).toBeInTheDocument();
});
