import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import StockForm from '../StockForm';

jest.mock('axios', () => ({ __esModule: true, default: { get: jest.fn(), post: jest.fn() } }));
jest.mock('../ProductForm', () => ({ __esModule: true, default: () => null }));

const product = (id, name) => ({ id, name, sku: `SKU-${id}`, brand: { name: 'Bosch' } });
const PRODUCTS = [product(1, 'Çamaşır A'), product(2, 'Çamaşır B'), product(3, 'Buzdolabı')];
const WAREHOUSES = [{ id: 7, name: 'Niğde', location: 'Merkez', warehouseType: 'STANDART' }];
const onSuccess = jest.fn();

const sheet = () => screen.getByRole('region', { name: 'İrsaliye dökümü' });
const totals = () => within(sheet()).getByRole('status');
const rows = () => within(sheet()).queryAllByRole('listitem');
const quantity = (name) => screen.getByRole('spinbutton', { name: `${name} miktarı` });
const write = (input, value) => fireEvent.change(input, { target: { value } });
const add = (name) => fireEvent.click(within(screen.getByRole('table')).getByText(name));
const show = async (props) => {
  render(<StockForm products={PRODUCTS} warehouses={WAREHOUSES} onSuccess={onSuccess} {...props} />);
  await waitFor(() => expect(axios.post).toHaveBeenCalled());
};

const save = () => act(async () => void fireEvent.click(screen.getByRole('button', { name: /Stok Kaydı/ })));
const bulk = () => axios.post.mock.calls.filter(([url]) => url === '/api/stocks/bulk');

beforeEach(() => {
  jest.clearAllMocks();
  axios.get.mockResolvedValue({ data: [] });
  axios.post.mockResolvedValue({ data: [] });
});

test('döküm ürün eklendikçe ve miktar yazıldıkça kalem ve toplam adedi gösterir', async () => {
  await show();
  expect(totals()).toHaveTextContent('0 kalem ürün0 toplam adet');
  add('Çamaşır A');
  add('Buzdolabı');
  expect(totals()).toHaveTextContent('2 kalem ürün0 toplam adet');
  expect(sheet()).toHaveTextContent('2 ürünün miktarı yazılmadı, toplama girmedi.');
  write(quantity('Çamaşır A'), '11');
  expect(totals()).toHaveTextContent('2 kalem ürün11 toplam adet');
  write(quantity('Buzdolabı'), '5');
  expect(totals()).toHaveTextContent('2 kalem ürün16 toplam adet');
  expect(sheet()).not.toHaveTextContent('miktarı yazılmadı');
  fireEvent.click(screen.getByRole('button', { name: 'Çamaşır A ürününü çıkar' }));
  expect(totals()).toHaveTextContent('1 kalem ürün5 toplam adet');
});

test('satırlar kâğıttaki gibi eklenme sırasıyla numaralanır; irsaliye bilgisi başta yazar', async () => {
  await show();
  add('Buzdolabı');
  add('Çamaşır A');
  expect(rows().map((row) => row.textContent)).toEqual([
    expect.stringMatching(/^1Buzdolabı/),
    expect.stringMatching(/^2Çamaşır A/),
  ]);
  expect(sheet()).toHaveTextContent('İrsaliye noYazılmadı');
  await act(async () => write(screen.getByLabelText('İrsaliye Numarası'), 'RDE2026'));
  write(screen.getByLabelText('İrsaliye Tarihi'), '2026-01-05');
  expect(sheet()).toHaveTextContent('İrsaliye noRDE2026Tarih05.01.2026DepoNiğde');
});

test('Enter formu göndermez, miktarı boş sıradaki satıra geçer', async () => {
  await show();
  ['Çamaşır A', 'Çamaşır B', 'Buzdolabı'].forEach(add);
  write(quantity('Çamaşır B'), '4');
  quantity('Çamaşır A').focus();
  fireEvent.keyDown(quantity('Çamaşır A'), { key: 'Enter' });
  expect(quantity('Buzdolabı')).toHaveFocus();
});

test('eksik miktar satırında yazar, kaydedilmez; tamamlanınca adetler gönderilir', async () => {
  await show();
  add('Çamaşır A');
  add('Çamaşır B');
  write(quantity('Çamaşır A'), '11');
  await save();
  expect(rows()[1]).toHaveTextContent('Geçerli bir miktar giriniz');
  expect(quantity('Çamaşır B')).toBeInvalid();
  expect(bulk()).toHaveLength(0);
  write(quantity('Çamaşır B'), '5');
  fireEvent.click(within(rows()[1]).getByRole('button', { name: /Min. stok/ }));
  write(screen.getByLabelText('İleri teslim satış'), '2');
  axios.post.mockResolvedValue({ data: [{}, {}] });
  await save();
  expect(bulk()[0][1]).toEqual([
    expect.objectContaining({ product: { id: 1 }, warehouse: { id: 7 }, quantity: 11, reservedQuantity: 0 }),
    expect.objectContaining({ product: { id: 2 }, quantity: 5, reservedQuantity: 2 }),
  ]);
  expect(onSuccess).toHaveBeenCalledWith({ close: false, message: '2 kalem, 16 adet stoğa eklendi.' });
});

test('kapalı alandaki küsurat kaydedilmez; alan açılır ve düzeltirken açık kalır', async () => {
  await show();
  add('Çamaşır A');
  write(quantity('Çamaşır A'), '3');
  const more = () => within(rows()[0]).getByRole('button', { name: /Min. stok/ });
  fireEvent.click(more());
  write(screen.getByLabelText('Min. stok'), '2.5');
  fireEvent.click(more());
  await save();
  expect(bulk()).toHaveLength(0);
  expect(rows()[0]).toHaveTextContent('Tam sayı giriniz');
  expect(screen.getByLabelText('Min. stok')).toHaveFocus();
  write(screen.getByLabelText('Min. stok'), '2');
  expect(screen.getByLabelText('Min. stok')).toHaveFocus();
});

test('arama hatalı satırı gizlemez, boşaltılan listeden sonrakine taşınmaz', async () => {
  const many = Array.from({ length: 9 }, (_, i) => product(i + 1, `Ürün ${i + 1}`));
  await show({ products: many });
  const search = () => screen.getByRole('searchbox', { name: 'Dökümde ara' });
  many.forEach(({ name }) => add(name));
  many.slice(1).forEach(({ name }) => write(quantity(name), '1'));
  write(search(), 'Ürün 9');
  expect(rows()).toHaveLength(1);
  await save();
  expect(quantity('Ürün 1')).toHaveFocus();
  write(search(), 'Ürün 9');
  fireEvent.click(screen.getByRole('button', { name: 'Listeyi boşalt' }));
  many.forEach(({ name }) => add(name));
  expect(rows()).toHaveLength(9);
});

// Satır yalnızca son irsaliyesini tutar; gösterilen sayı irsaliyeyle gelen değil, bugünkü stoktur.
test('önceki irsaliyenin sayısı depodaki stok olarak anlatılır', async () => {
  axios.get.mockResolvedValue({
    data: [{ irsaliyeNo: 'RDE2026', irsaliyeDate: null, stockCount: 4, totalQuantity: 198 }],
  });
  await show();
  jest.useFakeTimers();
  await act(async () => void fireEvent.focus(screen.getByLabelText('İrsaliye Numarası')));
  await act(async () => void jest.advanceTimersByTime(300));
  jest.useRealTimers();
  expect(screen.getByRole('button', { name: /RDE2026/ })).toHaveTextContent('4 ürün · stokta 198');
});
