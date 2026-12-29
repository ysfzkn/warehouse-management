import React from 'react';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import axios from 'axios';
import AdminOrders from '../AdminOrders';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), put: jest.fn(), delete: jest.fn() }));

/**
 * Makbuz her teslimat yöntemindeki siparişe bağlanabiliyor, ama sipariş detayı sevkiyatı yalnızca
 * "Kendi aracımızla" siparişte gösteriyordu. Malı makbuza yazılmış kargo siparişi hiçbir şey
 * ayarlanmamış gibi görünüyor, Kargoda yapılınca aynı mal bir de kargoyla gönderilebiliyordu.
 */

const planned = {
  id: 77,
  status: 'IN_TRANSIT',
  quantity: 2,
  returnedQuantity: 0,
  scheduledDeliveryAt: '2027-01-05T14:30:00',
  carrierPending: true,
  driverName: null,
  vehiclePlate: null,
  sourceWarehouse: { id: 1, name: 'Merkez' },
  customerFullName: 'Ayşe Yılmaz',
};
const onTheRoad = {
  ...planned,
  id: 78,
  scheduledDeliveryAt: null,
  carrierPending: false,
  driverName: 'Ali Kaya',
  vehiclePlate: '06 ABC 1',
};

let order;
let transfers;

beforeEach(() => {
  jest.clearAllMocks();
  order = {
    id: 5,
    orderNumber: 'ORD5',
    status: 'PREPARING',
    deliveryMethod: 'CARGO',
    customerName: 'Ayşe Yılmaz',
    items: [],
    statusHistory: [],
  };
  transfers = async () => ({ data: [planned] });
  axios.put.mockResolvedValue({ data: {} });
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/admin/orders') return { data: { content: [order], totalPages: 1, totalElements: 1 } };
    if (url === '/api/admin/orders/5') return { data: order };
    if (url === '/api/admin/orders/5/transfers') return transfers();
    if (url === '/api/admin/orders/5/allowed-transitions') {
      return {
        data: [
          { status: 'SHIPPED', label: 'Kargoda' },
          { status: 'CANCELLED', label: 'İptal' },
        ],
      };
    }
    return { data: {} };
  });
});

const openOrder = async () => {
  render(
    <MemoryRouter initialEntries={['/orders?orderNumber=ORD5']}>
      <AdminOrders />
    </MemoryRouter>
  );
  await screen.findByText('Teslimat Yöntemi');
};
const update = async (label) => {
  fireEvent.click(screen.getByRole('button', { name: /Durum Güncelle/ }));
  fireEvent.click(await screen.findByText(label, { selector: '.fw-medium' }));
  fireEvent.click(screen.getByRole('button', { name: 'Güncelle' }));
};
const sentStatuses = () => axios.put.mock.calls.map(([, body]) => body.status);

describe('Sipariş detayındaki sevkiyatlar', () => {
  test('kargo siparişine bağlı planlı makbuz tarihiyle "Planlandı" görünür', async () => {
    await openOrder();
    await screen.findByText('Transfer #77');
    expect(screen.getByText('Planlandı')).toBeInTheDocument();
    expect(screen.getByText(/05\.01\.2027.*14:30/)).toBeInTheDocument();
    expect(screen.queryByText('Yolda')).not.toBeInTheDocument();
    expect(screen.queryByText('·')).not.toBeInTheDocument();
  });

  test('yoldaki sevkiyat şoförü ve plakasıyla "Yolda" görünür', async () => {
    order.deliveryMethod = 'OWN_TRANSFER';
    transfers = async () => ({ data: [onTheRoad] });
    await openOrder();
    await screen.findByText('Transfer #78');
    expect(screen.getByText('Yolda')).toBeInTheDocument();
    expect(screen.getByText('Ali Kaya · 06 ABC 1')).toBeInTheDocument();
  });

  test('bağlı sevkiyatı olmayan kargo siparişinde sevkiyat alanı çıkmaz', async () => {
    transfers = async () => ({ data: [] });
    await openOrder();
    expect(screen.queryByText('Bağlı sevkiyatlar')).not.toBeInTheDocument();
    expect(screen.queryByText(/henüz sevkiyat kaydı açılmadı/)).not.toBeInTheDocument();
  });
});

describe('Kargoda yapmadan önce sorulur', () => {
  test('sevkiyatı adıyla sorar; vazgeçilince durum değişmez, yazılan not durur', async () => {
    await openOrder();
    fireEvent.click(screen.getByRole('button', { name: /Durum Güncelle/ }));
    fireEvent.change(screen.getByPlaceholderText('Durum değişikliği sebebi...'), {
      target: { value: 'Acele' },
    });
    fireEvent.click(await screen.findByText('Kargoda', { selector: '.fw-medium' }));
    fireEvent.click(screen.getByRole('button', { name: 'Güncelle' }));

    expect(await screen.findByText(/Transfer #77 \(Planlandı, 05\.01\.2027/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Vazgeç' }));

    expect(await screen.findByPlaceholderText('Durum değişikliği sebebi...')).toHaveValue('Acele');
    expect(axios.put).not.toHaveBeenCalled();
  });

  test('onaylanınca durum değişir', async () => {
    await openOrder();
    await update('Kargoda');
    fireEvent.click(await screen.findByRole('button', { name: 'Yine de Kargoda yap' }));
    await waitFor(() => expect(sentStatuses()).toEqual(['SHIPPED']));
  });

  test('sevkiyatlar okunamazsa sessizce geçmez, yine sorar', async () => {
    transfers = async () => {
      throw new Error('ağ');
    };
    await openOrder();
    await update('Kargoda');
    expect(await screen.findByText(/sevkiyatlar okunamadı/)).toBeInTheDocument();
    expect(axios.put).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Vazgeç' }));
  });

  test.each([
    ['iptal edilmiş', { status: 'CANCELLED' }],
    ['malı tümüyle geri dönmüş', { status: 'COMPLETED', returnedQuantity: 2 }],
  ])('%s sevkiyat için sorulmaz', async (_, change) => {
    transfers = async () => ({ data: [{ ...planned, ...change }] });
    await openOrder();
    await update('Kargoda');
    await waitFor(() => expect(sentStatuses()).toEqual(['SHIPPED']));
  });

  test('başka durumlar için sorulmaz', async () => {
    await openOrder();
    await update('İptal');
    await waitFor(() => expect(sentStatuses()).toEqual(['CANCELLED']));
  });
});
