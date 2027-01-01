import React from 'react';
import { configure, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import axios from 'axios';
import Stock from '../Stock';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), put: jest.fn(), delete: jest.fn() }));

/**
 * İki eksik listesi Stok sayfasının içindedir. Sayfanın genel yenilemesi (fetchAllData) her şeyi
 * yükleniyor ekranına çevirip açık pencereyi söküyor; stok eklendikten sonra listeler ve sayaçlar
 * yerinde yenilenmeli.
 */

const washer = { id: 5, name: 'Çamaşır Makinesi X', sku: 'CM' };
const oven = { id: 6, name: 'Fırın Y', sku: 'FR' };
const depot = { id: 1, name: 'Merkez' };
let negativeRows;
let supplyTotal;

const negativeRow = (stockId, product) => ({ stockId, product, warehouse: depot, missing: 3, receipts: [] });
const callsTo = (url) => axios.get.mock.calls.filter(([called]) => called === url).length;
const tab = (name) => screen.findByRole('radio', { name });

beforeEach(() => {
  configure({ asyncUtilTimeout: 4000 });
  jest.clearAllMocks();
  localStorage.setItem('auth_role', 'ADMIN');
  negativeRows = [negativeRow(11, washer), negativeRow(12, oven)];
  supplyTotal = 1;
  axios.get.mockImplementation(async (url, config) => {
    if (url === '/api/stocks/negative') return { data: { total: negativeRows.length, items: negativeRows } };
    if (url === '/api/stocks/supply-needs') {
      const page = config.params.page;
      const items =
        page * config.params.size < supplyTotal ? [{ ...negativeRow(100 + page, oven), holders: [] }] : [];
      return { data: { total: supplyTotal, items } };
    }
    if (url === '/api/stock-transfers/90') {
      return { data: { id: 90, status: 'COMPLETED', sourceWarehouse: depot, items: [] } };
    }
    return { data: { content: [], totalPages: 1, totalElements: 0 } };
  });
  axios.put.mockImplementation(async () => ({ status: 200, data: {} }));
});

const open = () =>
  render(
    <MemoryRouter>
      <Stock />
    </MemoryRouter>
  );

/** Yönetici şifresi soran pencereyi doldurup ekler. */
const addStock = async (quantity) => {
  fireEvent.change(await screen.findByLabelText(/Eklenecek Miktar/), { target: { value: quantity } });
  fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
  fireEvent.change(await screen.findByPlaceholderText('Güvenlik şifresi'), { target: { value: '1234' } });
  fireEvent.click(screen.getByRole('button', { name: 'Onayla' }));
};

test('sayaçlar listeyi açmadan görünür; liste açılınca stok tablosu ve filtreler çekilir', async () => {
  open();

  expect(await tab('Tedarik Edilecek (1)')).not.toBeChecked();
  fireEvent.click(await tab('Eksi Stok (2)'));

  expect(await screen.findByText('Fırın Y')).toBeInTheDocument();
  expect(screen.queryByText('Henüz stok kaydı bulunmuyor')).not.toBeInTheDocument();
  expect(screen.queryByText('Sayfa Boyutu')).not.toBeInTheDocument();
  expect(await tab(/Tüm Stok/)).not.toBeChecked();

  fireEvent.click(await tab(/Tüm Stok/));
  expect(screen.queryByText('Fırın Y')).not.toBeInTheDocument();
  expect(screen.getByText('Henüz stok kaydı bulunmuyor')).toBeInTheDocument();
});

test('stok eklenince pencere sonucu gösterir, listeler yerinde yenilenir', async () => {
  open();
  fireEvent.click(await tab('Eksi Stok (2)'));
  fireEvent.click(await screen.findByRole('button', { name: 'Çamaşır Makinesi X için stok ekle' }));
  fireEvent.change(screen.getByLabelText(/Eklenecek Miktar/), { target: { value: '10' } });
  expect(screen.getByText(/Eklendikten sonra stok/)).toHaveTextContent('-3 + 10 = 7');

  const productLoads = callsTo('/api/products');
  axios.put.mockImplementation(async () => {
    negativeRows = [negativeRow(12, oven)];
    supplyTotal = 0;
    return { status: 200, data: {} };
  });
  await addStock('10');

  expect(await tab('Eksi Stok (1)')).toBeChecked();
  expect(await tab('Tedarik Edilecek (0)')).toBeInTheDocument();
  expect(axios.put.mock.calls[0][0]).toBe('/api/stocks/11/add');
  expect(screen.queryByLabelText(/Eklenecek Miktar/)).not.toBeInTheDocument();
  expect(callsTo('/api/products')).toBe(productLoads);
});

test('kayıttan sonra açılan başka satırın penceresi yenilemede kapanmaz', async () => {
  open();
  fireEvent.click(await tab('Eksi Stok (2)'));
  fireEvent.click(await screen.findByRole('button', { name: 'Çamaşır Makinesi X için stok ekle' }));
  await addStock('10');
  await screen.findByText(/Stok başarıyla eklendi!/);
  negativeRows = [negativeRow(12, oven)];

  fireEvent.click(screen.getByRole('button', { name: 'İptal' }));
  fireEvent.click(screen.getByRole('button', { name: 'Fırın Y için stok ekle' }));
  fireEvent.change(screen.getByLabelText(/Eklenecek Miktar/), { target: { value: '4' } });

  expect(await tab('Eksi Stok (1)')).toBeInTheDocument();
  expect(screen.getByLabelText(/Eklenecek Miktar/)).toHaveValue(4);
});

test('son sayfadaki tek satır kapanınca bir önceki sayfa gösterilir', async () => {
  supplyTotal = 51;
  open();
  fireEvent.click(await tab('Tedarik Edilecek (51)'));
  fireEvent.click(await screen.findByRole('button', { name: 'Sonraki sayfa' }));
  await waitFor(() =>
    expect(screen.getByRole('button', { name: '2' })).toHaveAttribute('aria-current', 'page')
  );

  supplyTotal = 50;
  fireEvent.click(await tab(/Tüm Stok/));
  fireEvent.click(await tab(/Tedarik Edilecek/));

  expect(await tab('Tedarik Edilecek (50)')).toBeChecked();
  expect(await screen.findByText('Gösterilen kayıt: 1/50')).toBeInTheDocument();
});

test('eksiye yol açan makbuz sevkiyat ayrıntısını açar', async () => {
  negativeRows = [
    {
      ...negativeRow(11, washer),
      receipts: [{ receiptNo: 'MKB-9', transferId: 90, quantity: 3, date: '2026-12-28' }],
    },
  ];
  open();
  fireEvent.click(await tab('Eksi Stok (1)'));
  fireEvent.click(await screen.findByRole('button', { name: 'MKB-9' }));

  expect(await screen.findByText(/Transfer 90 Detayı/)).toBeInTheDocument();
});

test('sayaç okunamadıysa 0 yazmaz', async () => {
  const answer = axios.get.getMockImplementation();
  axios.get.mockImplementation(async (url, config) => {
    if (url === '/api/stocks/negative') throw new Error('500');
    return answer(url, config);
  });
  open();

  expect(await tab('Tedarik Edilecek (1)')).toBeInTheDocument();
  fireEvent.click(await tab('Eksi Stok (?)'));
  expect(await screen.findByText('Liste yüklenemedi')).toBeInTheDocument();
});

test('rezerve sütununun gizli olduğu genişlikte de döküm miktarın altından açılır', async () => {
  const row = {
    id: 10,
    quantity: 3,
    reservedQuantity: 2,
    availableQuantity: 1,
    product: washer,
    warehouse: depot,
  };
  const answer = axios.get.getMockImplementation();
  axios.get.mockImplementation(async (url, config) =>
    url === '/api/stocks'
      ? { data: { content: [row], totalPages: 1, totalElements: 1 } }
      : answer(url, config)
  );
  open();

  await screen.findAllByText('Çamaşır Makinesi X');
  // Sütun xxl'de açılır; miktarın altındaki satır tam o genişlikte gizlenir.
  const underQuantity = within(screen.getByRole('table')).getByText(/^İleri Teslim Satış:/);
  expect(underQuantity).toHaveClass('d-xxl-none');
  fireEvent.click(within(underQuantity).getByRole('button', { name: /2 adet ileri teslim satış/ }));
  expect(await screen.findByText('Rezerveyi kim tutuyor?')).toBeInTheDocument();
});
