import React from 'react';
import { configure, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import ServiceHandoverModal from '../ServiceHandoverModal';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn() }));

/**
 * Müşterinin siparişi için ayrılan mal makbuzu engelliyordu; engellemediğinde de stok hem
 * makbuzda hem sipariş tesliminde düşüyordu. Form siparişi sormalı, verilen karar dayandığı
 * telefon ya da ürün değişince gözden geçirilmeli ve yazılanlar hiçbir yanıtta kaybolmamalı.
 */

const SUGGESTIONS = '/api/stock-transfers/order-suggestions';
const HANDOVER = '/api/stock-transfers/service-handover';
const AYSE_PHONE = '555 987 65 43';
const OTHER_PHONE = '555 111 22 33';
const MERKEZ = { id: 1, name: 'Merkez' };

const fridge = {
  id: 10,
  quantity: 1,
  reservedQuantity: 1,
  product: { id: 5, name: 'Buzdolabı Y', sku: 'BZ' },
  warehouse: MERKEZ,
};
const oven = {
  id: 11,
  quantity: 4,
  reservedQuantity: 0,
  product: { id: 6, name: 'Fırın X', sku: 'FR' },
  warehouse: MERKEZ,
};

const suggestion = (orderId, extra) => ({
  orderId,
  orderNumber: `ORD${orderId}`,
  customerName: 'Ayşe Yılmaz',
  phoneMatches: false,
  linkable: true,
  blockReason: null,
  lines: [{ productId: 5, productName: 'Buzdolabı Y', remaining: 1, warehouseName: 'Merkez' }],
  ...extra,
});

let suggest;
let handOver;

beforeEach(() => {
  configure({ asyncUtilTimeout: 4000 });
  jest.clearAllMocks();
  suggest = () => [];
  handOver = () => ({ receipt: { receiptNo: 'DCM-1' }, transfer: { id: 77 } });
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/warehouses') return { data: [MERKEZ] };
    if (url === '/api/stocks/warehouse/1') return { data: [oven, fridge] };
    if (url === '/api/stocks/10/reservations') {
      return {
        data: {
          reserved: 1,
          unexplained: 0,
          lines: [{ source: 'ORDER', reference: 'ORD1', customerName: 'Ayşe Yılmaz', quantity: 1 }],
        },
      };
    }
    return { data: [] };
  });
  axios.post.mockImplementation(async (url, body) => {
    if (url === SUGGESTIONS) return { data: await suggest(body) };
    if (url === HANDOVER) return { data: await handOver(body) };
    throw new Error(`beklenmeyen istek: ${url}`);
  });
});

const refuse = (status, errorCode, message) => {
  const error = new Error(message);
  error.response = { status, data: { errorCode, message } };
  throw error;
};
const calls = (url) => axios.post.mock.calls.filter(([called]) => called === url).map(([, body]) => body);
const save = () => fireEvent.click(screen.getByRole('button', { name: /Çıkışı Kaydet/ }));
const typePhone = (value) => fireEvent.change(screen.getByLabelText(/^Telefon/), { target: { value } });
const pick = async (name) => fireEvent.click(await screen.findByRole('radio', { name }));
const addToReceipt = (quantity = 1) => {
  fireEvent.change(screen.getByLabelText('Adet'), { target: { value: String(quantity) } });
  fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
};

const openForm = async (phone = AYSE_PHONE) => {
  render(<ServiceHandoverModal onClose={() => {}} />);
  fireEvent.change(await screen.findByLabelText(/Adı Soyadı/), { target: { value: 'Ayşe Yılmaz' } });
  fireEvent.change(screen.getByLabelText(/^Adres/), { target: { value: 'Niğde' } });
  typePhone(phone);
};

const openWithOven = async (phone) => {
  await openForm(phone);
  await pick('Fırın X');
  addToReceipt();
};

const expectFormKept = () => {
  expect(screen.getByLabelText(/Adı Soyadı/)).toHaveValue('Ayşe Yılmaz');
  expect(screen.getByLabelText(/^Adres/)).toHaveValue('Niğde');
  expect(screen.getByRole('button', { name: 'Kaldır' })).toBeInTheDocument();
};

describe('ServiceHandoverModal sipariş bağlantısı', () => {
  test('siparişe ayrılmış son ürün, sipariş seçilince makbuza eklenir ve bağlı gider', async () => {
    suggest = () => [suggestion(1, { phoneMatches: true })];
    await openForm();
    await pick('Buzdolabı Y');
    addToReceipt();
    expect(screen.getByText(/en fazla adet: 0/)).toBeInTheDocument();

    await pick(/ORD1/);
    expect(screen.queryByText(/en fazla adet: 0/)).not.toBeInTheDocument();
    addToReceipt();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0]).toMatchObject({
      orderId: 1,
      orderLinkDeclined: false,
      items: [{ stockId: 10, productId: 5, quantity: 1 }],
    });
  });

  test('telefon eşleşiyorsa seçim yapılmadan kaydedilemez', async () => {
    suggest = () => [suggestion(1, { phoneMatches: true })];
    await openWithOven();
    await screen.findByRole('radio', { name: /ORD1/ });
    save();

    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expect(calls(HANDOVER)).toHaveLength(0);
    expectFormKept();
  });

  test('"Siparişe bağlama" geçerli bir seçimdir', async () => {
    suggest = () => [suggestion(1, { phoneMatches: true })];
    await openWithOven();
    await pick('Siparişe bağlama');
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0]).toMatchObject({ orderId: null, orderLinkDeclined: true });
  });

  test('telefon yalnızca istek gövdesinde ve tamamlanınca gider', async () => {
    await openWithOven('555 98');
    await waitFor(() => expect(calls(SUGGESTIONS)).toHaveLength(1));
    expect(calls(SUGGESTIONS)[0]).toEqual({ productIds: [6], customerPhone: null });
    typePhone(AYSE_PHONE);
    await waitFor(() => expect(calls(SUGGESTIONS)).toHaveLength(2));
    expect(calls(SUGGESTIONS)[1]).toEqual({ productIds: [6], customerPhone: '+905559876543' });
    [...axios.get.mock.calls, ...axios.post.mock.calls].forEach(([url]) =>
      expect(url).not.toMatch(/555|987/)
    );
  });

  test('kaydetmeden hemen önce değişen telefon için eski karar gönderilmez', async () => {
    suggest = (body) => [suggestion(2, { phoneMatches: body.customerPhone === '+905551112233' })];
    await openWithOven();
    await pick('Siparişe bağlama');
    typePhone(OTHER_PHONE);
    save();

    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('müşteri değişince önceki müşterinin siparişine bağlı kalmaz, yeniden sorulur', async () => {
    suggest = (body) => [suggestion(1, { phoneMatches: body.customerPhone === '+905559876543' })];
    await openWithOven();
    await pick(/ORD1/);
    typePhone(OTHER_PHONE);

    expect(await screen.findByText(/Seçtiğiniz sipariş artık/)).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /ORD1/ })).not.toBeChecked();
    save();
    await waitFor(() => expect(screen.getByRole('button', { name: /Çıkışı Kaydet/ })).toBeEnabled());
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('geç gelen eski yanıt yeni listenin yerine geçmez', async () => {
    let answerFirst;
    suggest = (body) =>
      body.customerPhone === '+905559876543'
        ? new Promise((resolve) => {
            answerFirst = () => resolve([suggestion(1, { phoneMatches: true })]);
          })
        : [suggestion(2)];
    await openWithOven();
    await waitFor(() => expect(answerFirst).toBeDefined());
    typePhone(OTHER_PHONE);
    await screen.findByRole('radio', { name: /ORD2/ });
    answerFirst();
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(screen.getByRole('radio', { name: /ORD2/ })).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: /ORD1/ })).not.toBeInTheDocument();
  });

  test('öneriler yüklenemezse form yine kaydeder', async () => {
    suggest = () => refuse(500, 'X', 'patladı');
    await openWithOven();
    expect(await screen.findByText(/Siparişler yüklenemedi/)).toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0]).toMatchObject({ orderId: null, orderLinkDeclined: false });
  });

  test('sunucu karar isterse seçim çıkar; öneriler yüklenemese de devam edilebilir', async () => {
    suggest = () => refuse(500, 'X', 'patladı');
    handOver = (body) =>
      body.orderLinkDeclined
        ? { receipt: { receiptNo: 'DCM-2' }, transfer: { id: 78 } }
        : refuse(409, 'TRANSFER_011', 'Bu müşterinin açık siparişi var.');
    await openWithOven();
    await screen.findByText(/Siparişler yüklenemedi/);
    save();

    expect(await screen.findByText('Bu müşterinin açık siparişi var.')).toBeInTheDocument();
    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expectFormKept();
    await pick('Siparişe bağlama');
    save();
    expect(await screen.findByText('DCM-2')).toBeInTheDocument();
  });

  test('siparişin durumu değiştiyse öneriler yenilenir, seçim yeniden istenir', async () => {
    let closed = false;
    suggest = () => (closed ? [] : [suggestion(1)]);
    handOver = () => {
      closed = true;
      return refuse(400, 'VALIDATION_001', 'Siparişin durumu değişti; makbuz artık bu siparişe bağlanamaz.');
    };
    await openWithOven();
    await pick(/ORD1/);
    // Bağlanan siparişin ürünü makbuzda olmalı; yoksa istek hiç gitmez.
    await pick('Buzdolabı Y');
    addToReceipt();
    save();

    expect(await screen.findByText(/Siparişin durumu değişti/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('radio', { name: /ORD1/ })).not.toBeInTheDocument());
    expect(screen.getByLabelText(/Adı Soyadı/)).toHaveValue('Ayşe Yılmaz');
    save();
    await waitFor(() => expect(screen.getByRole('button', { name: /Çıkışı Kaydet/ })).toBeEnabled());
    expect(calls(HANDOVER)).toHaveLength(1);
  });

  test('ürünü makbuzda olmayan siparişe bağlanmaz', async () => {
    suggest = () => [suggestion(1)];
    await openWithOven();
    await pick('Buzdolabı Y');
    await pick(/ORD1/);
    save();

    expect(await screen.findByText(/siparişin ürünü makbuzda yok/)).toBeInTheDocument();
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('yetersiz stok uyarısından rezerveyi kimin tuttuğu açılır, form yerinde kalır', async () => {
    await openWithOven();
    await pick('Buzdolabı Y');
    addToReceipt();
    fireEvent.click(screen.getByRole('button', { name: /Rezerveyi kim tutuyor/ }));

    expect(await screen.findByRole('row', { name: /Sipariş ORD1 Ayşe Yılmaz 1/ })).toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole('dialog', { name: /Rezerve/ }), { key: 'Escape' });
    expect(screen.queryByRole('row', { name: /ORD1/ })).not.toBeInTheDocument();
    expectFormKept();
  });
});
