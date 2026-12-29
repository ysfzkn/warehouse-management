import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import HandoverContentsEditModal from '../HandoverContentsEditModal';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), put: jest.fn() }));

/**
 * Düzeltme ekranı, rafta kalmayan malı makbuza yazdırmıyordu; oysa mal çoktan çıkmış oluyordu.
 * Yeni makbuzla aynı soru sorulur, emanet depoda bugünkü sınır sürer.
 */

const MERKEZ = { id: 1, name: 'Merkez', warehouseType: 'STANDART' };
const SUBE = { id: 2, name: 'Şube', warehouseType: 'STANDART' };
const EMANET = { id: 3, name: 'Emanet', warehouseType: 'EMANET_DEPO' };
const fridge = { id: 5, name: 'Buzdolabı Y', sku: 'BZ' };
const receipt = { id: 70, kind: 'SERVICE_HANDOVER', receiptNo: 'DCM-7', revision: 1 };

let stocks;
let transfer;
let onSaved;
let onClose;

const row = (id, warehouse, quantity) => ({
  id,
  quantity,
  reservedQuantity: 0,
  consignedQuantity: 0,
  product: fridge,
  warehouse,
});

beforeEach(() => {
  jest.clearAllMocks();
  window.HTMLElement.prototype.scrollIntoView = jest.fn();
  onSaved = jest.fn();
  onClose = jest.fn();
  // Makbuzdaki 2 adet zaten düşmüş; rafta 0 var.
  stocks = { 1: [row(10, MERKEZ, 0)], 2: [], 3: [row(30, EMANET, 0)] };
  transfer = {
    id: 77,
    status: 'COMPLETED',
    sourceWarehouse: MERKEZ,
    customerFullName: 'Ayşe Yılmaz',
    updatedAt: '2026-12-29T10:00:00',
    items: [{ id: 1, stockId: 10, product: fridge, quantity: 2 }],
  };
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/warehouses') return { data: [MERKEZ, SUBE, EMANET] };
    if (url === '/api/admin/stock-transfers/77') return { data: transfer };
    if (url === '/api/products') {
      return { data: { content: [{ id: 9, name: 'Askılı Dolap', sku: 'AD' }], totalPages: 1 } };
    }
    const depot = url.match(/^\/api\/stocks\/warehouse\/(\d+)$/);
    if (depot) return { data: stocks[depot[1]] };
    throw new Error(`beklenmeyen istek: ${url}`);
  });
});

const answer = (status, data) => Object.assign(new Error('ret'), { response: { status, data } });
const shortage = (count) => ({
  stockId: 10,
  productId: 5,
  productName: 'Buzdolabı Y',
  warehouseName: 'Merkez',
  available: 0,
  requested: count,
  shortage: count,
  onShelf: 0,
  blockedByConsignment: false,
});
const ask = (count) => answer(409, { errorCode: 'STOCK_006', shortages: [shortage(count)] });

const openForm = async () => {
  render(
    <HandoverContentsEditModal transfer={{ id: 77 }} receipt={receipt} onClose={onClose} onSaved={onSaved} />
  );
  await screen.findByLabelText('Buzdolabı Y adedi');
  await screen.findByRole('radio', { name: 'Buzdolabı Y' });
  fireEvent.change(screen.getByLabelText(/Düzenleme Sebebi/), { target: { value: 'Eksik yazılmış' } });
};
const setQuantity = (value) =>
  fireEvent.change(screen.getByLabelText('Buzdolabı Y adedi'), { target: { value: String(value) } });
const review = () => fireEvent.click(screen.getByRole('button', { name: /Gözden Geçir/ }));
const save = () => fireEvent.click(screen.getByRole('button', { name: /Onayla ve Stoğu Düzelt/ }));
const confirm = () => fireEvent.click(screen.getByRole('button', { name: 'Eksiğe düşerek kaydet' }));
const dialog = () => screen.findByRole('dialog', { name: /Stok yetmiyor/ });
const sent = () => axios.put.mock.calls.map(([, body]) => body);

describe('HandoverContentsEditModal eksik stok', () => {
  test('artırılan adet uyarılır, sorulur ve onayla kaydedilir', async () => {
    axios.put.mockRejectedValueOnce(ask(1)).mockResolvedValueOnce({ data: { ok: true } });
    await openForm();
    expect(screen.queryByText(/eksik/)).not.toBeInTheDocument();
    setQuantity(3);
    expect(screen.getByText(/Stok yetmiyor: 1 eksik/)).toBeInTheDocument();
    expect(screen.getByLabelText('Buzdolabı Y adedi')).toBeValid();
    review();
    save();
    await dialog();
    confirm();

    await waitFor(() => expect(onSaved).toHaveBeenCalledWith({ ok: true }));
    expect(sent()[0].acknowledgedShortages).toEqual([]);
    expect(sent()[1]).toMatchObject({
      acknowledgedShortages: [{ productId: 5, quantity: 1 }],
      items: [{ stockId: 10, productId: 5, quantity: 3 }],
    });
  });

  test('"Geri dön" ve Esc yalnızca soruyu kapatır, yazılanlar durur', async () => {
    axios.put.mockRejectedValue(ask(1));
    await openForm();
    setQuantity(3);
    review();
    save();
    fireEvent.keyDown(await dialog(), { key: 'Escape' });

    expect(screen.queryByRole('dialog', { name: /Stok yetmiyor/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Onayla ve Stoğu Düzelt/ })).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: /Düzenlemeye Dön/ }));
    expect(await screen.findByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
    expect(screen.getByLabelText(/Düzenleme Sebebi/)).toHaveValue('Eksik yazılmış');
    expect(onClose).not.toHaveBeenCalled();
  });

  test('onaylı kayıt başka nedenle reddedilirse soru kapanır, neden formda görünür', async () => {
    axios.put
      .mockRejectedValueOnce(ask(1))
      .mockRejectedValueOnce(answer(409, { message: 'Kayıt başkası tarafından değiştirildi.' }));
    await openForm();
    setQuantity(3);
    review();
    save();
    await dialog();
    confirm();

    expect(await screen.findByText('Kayıt başkası tarafından değiştirildi.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: /Stok yetmiyor/ })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
  });

  test('yeni depoda kaydı olmayan ürün satır numarası olmadan gönderilir', async () => {
    axios.put.mockResolvedValue({ data: {} });
    await openForm();
    fireEvent.change(screen.getByLabelText('Depo'), { target: { value: '2' } });
    expect(await screen.findByText(/Stok yetmiyor: 2 eksik/)).toBeInTheDocument();
    review();
    save();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0]).toMatchObject({
      sourceWarehouseId: 2,
      items: [{ stockId: null, productId: 5, quantity: 2 }],
    });
  });

  test('depoda kaydı olmayan ürün makbuza yeni kalem olarak eklenir', async () => {
    axios.put.mockResolvedValue({ data: {} });
    await openForm();
    fireEvent.change(screen.getByPlaceholderText(/Ürün adı, stok kodu/), { target: { value: 'dolap' } });
    fireEvent.click(screen.getByRole('button', { name: /kaydı olmayan ürünlerde ara/ }));
    fireEvent.click(await screen.findByRole('radio', { name: 'Askılı Dolap' }));
    fireEvent.change(screen.getByLabelText('Adet'), { target: { value: '1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
    expect(screen.getByLabelText('Askılı Dolap adedi')).toHaveValue(1);
    review();
    save();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0].items).toEqual([
      { stockId: 10, productId: 5, quantity: 2 },
      { stockId: null, productId: 9, quantity: 1 },
    ]);
  });

  test('emanet depoda sınır aşılamaz', async () => {
    transfer.sourceWarehouse = EMANET;
    transfer.items[0].stockId = 30;
    await openForm();
    setQuantity(3);
    expect(screen.getByText('En fazla 2 adet çıkılabilir.')).toBeInTheDocument();
    review();
    expect(screen.queryByRole('button', { name: /Onayla ve Stoğu Düzelt/ })).not.toBeInTheDocument();
  });
});

/**
 * Sınır siparişin açık payını saymıyordu: sunucunun kabul ettiği düzeltme emanet depoda
 * engelleniyor, öbür depolarda "Stok yetmiyor" uyarısı boş yere çıkıyordu.
 */
describe('HandoverContentsEditModal bağlı siparişin payı', () => {
  const linkTo = (warehouse, stockId, status, remaining) => {
    transfer = {
      ...transfer,
      orderId: 9,
      orderNumber: 'ORD9',
      sourceWarehouse: warehouse,
      items: [{ id: 1, stockId, product: fridge, quantity: 2 }],
    };
    axios.post.mockResolvedValue({
      data: [{ orderId: 9, status, lines: [{ productId: 5, remaining, warehouseName: warehouse.name }] }],
    });
  };
  const reserved = (id, warehouse, units) => ({ ...row(id, warehouse, units), reservedQuantity: units });

  test('emanet depoda siparişe ayrılmış mal kadar artırılabilir, fazlası engellenir', async () => {
    linkTo(EMANET, 30, 'PREPARING', 1);
    stocks[3] = [reserved(30, EMANET, 1)];
    axios.put.mockResolvedValue({ data: {} });
    await openForm();
    setQuantity(4);
    expect(screen.getByText('En fazla 3 adet çıkılabilir.')).toBeInTheDocument();
    setQuantity(3);
    review();
    save();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0].items).toEqual([{ stockId: 30, productId: 5, quantity: 3 }]);
  });

  test('siparişe ayrılmış mal için "Stok yetmiyor" uyarısı çıkmaz', async () => {
    linkTo(MERKEZ, 10, 'PREPARING', 1);
    stocks[1] = [reserved(10, MERKEZ, 1)];
    await openForm();
    setQuantity(3);
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
    setQuantity(4);
    expect(screen.getByText(/Stok yetmiyor: 1 eksik/)).toBeInTheDocument();
  });

  test('siparişin tesliminde stoktan düşmüş mal yeniden stoktan istenmez', async () => {
    linkTo(MERKEZ, 10, 'DELIVERED', 1);
    await openForm();
    setQuantity(3);
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
    expect(axios.post).toHaveBeenCalledWith('/api/stock-transfers/order-suggestions', {
      orderId: 9,
      includeDelivered: true,
    });
  });

  test('siparişin payı okunamazsa sınır uydurulmaz, yeniden denenir', async () => {
    linkTo(MERKEZ, 10, 'PREPARING', 1);
    stocks[1] = [reserved(10, MERKEZ, 1)];
    axios.post.mockRejectedValueOnce(answer(500, { message: 'Sipariş okunamadı.' }));
    render(
      <HandoverContentsEditModal
        transfer={{ id: 77 }}
        receipt={receipt}
        onClose={onClose}
        onSaved={onSaved}
      />
    );
    expect(await screen.findByText('Sipariş okunamadı.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Tekrar Dene' }));
    expect(await screen.findByLabelText('Buzdolabı Y adedi')).toBeInTheDocument();
  });
});
