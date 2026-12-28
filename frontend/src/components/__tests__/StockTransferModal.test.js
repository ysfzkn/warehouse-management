import React from 'react';
import { configure, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import StockTransferModal from '../StockTransferModal';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), delete: jest.fn() }));

/**
 * Siparişin tam adedi kullanılabilire ekleniyordu; bir kısmı çıkmış siparişte form olmayan malı
 * var gösterip çıkanı ikinci kez yolluyordu. Yalnızca sunucunun bildirdiği kalan pay sayılır.
 */

const MERKEZ = { id: 1, name: 'Merkez' };
const order = {
  id: 1,
  orderNumber: 'ORD1',
  customerName: 'Ayşe Yılmaz',
  customerPhone: '+905559876543',
  customerAddress: 'Niğde',
  items: [{ productId: 5, productName: 'Buzdolabı Y', stockId: 10, warehouseId: 1, quantity: 3 }],
};
// Üçünden biri çıktı: rafta 2 kaldı, ikisi de bu siparişe ayrılmış.
const leftOnShelf = {
  id: 10,
  quantity: 2,
  reservedQuantity: 2,
  availableQuantity: 0,
  product: { id: 5, name: 'Buzdolabı Y', sku: 'BZ' },
  warehouse: MERKEZ,
};
const remaining = {
  orderId: 1,
  linkable: true,
  lines: [{ productId: 5, productName: 'Buzdolabı Y', remaining: 2, warehouseName: 'Merkez' }],
};

let shelf;

beforeEach(() => {
  configure({ asyncUtilTimeout: 4000 });
  jest.clearAllMocks();
  jest.spyOn(console, 'log').mockImplementation(() => {});
  shelf = leftOnShelf;
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/warehouses') return { data: [MERKEZ] };
    if (url === '/api/stocks/warehouse/1') return { data: [shelf] };
    return { data: [] };
  });
});

afterEach(() => jest.restoreAllMocks());

const quantityField = () => screen.findByDisplayValue(/^\d+$/, { selector: 'input[type="number"][max]' });

describe('StockTransferModal siparişe bağlı sevkiyat', () => {
  test('transfer ekranı kısmen çıkmış siparişin yalnızca kalanını ekler', async () => {
    axios.post.mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);

    const quantity = await quantityField();
    await waitFor(() => expect(quantity).toHaveValue(2));
    expect(quantity).toHaveAttribute('max', '2');
    expect(axios.post).toHaveBeenCalledWith('/api/stock-transfers/order-suggestions', { orderId: 1 });
  });

  test('rafta başka mal olsa da siparişin kalanından fazlası hazır gelmez', async () => {
    shelf = { ...leftOnShelf, quantity: 9, availableQuantity: 7 };
    axios.post.mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);

    const quantity = await quantityField();
    expect(quantity).toHaveValue(2);
    await waitFor(() => expect(quantity).toHaveAttribute('max', '9'));
  });

  test('kalan pay okunamazsa bunu söyler ve yeniden dener', async () => {
    axios.post.mockRejectedValueOnce(new Error('ağ')).mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);

    expect(await screen.findByText(/Siparişin ayrılmış ürünleri yüklenemedi/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));
    const quantity = await quantityField();
    await waitFor(() => expect(quantity).toHaveAttribute('max', '2'));
  });
});
