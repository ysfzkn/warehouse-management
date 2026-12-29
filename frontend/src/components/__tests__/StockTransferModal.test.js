import React from 'react';
import { act, configure, fireEvent, render, screen, waitFor } from '@testing-library/react';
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

  test('siparişin ancak tamamı teslim edilince "Teslim Edildi" olacağını söyler', async () => {
    axios.post.mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);

    await quantityField();
    expect(screen.getByText(/siparişinin sevkiyatı hazırlanıyor/)).toHaveTextContent(
      'tamamı teslim edilince Teslim Edildi olur; bir kısmı çıkarsa değişmez'
    );
  });

  test('rafta başka mal olsa da siparişin kalanından fazlası hazır gelmez', async () => {
    shelf = { ...leftOnShelf, quantity: 9, availableQuantity: 7 };
    axios.post.mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);

    const quantity = await quantityField();
    expect(quantity).toHaveValue(2);
    await waitFor(() => expect(quantity).toHaveAttribute('max', '9'));
  });

  test('geç gelen eski stok yanıtı siparişin kalanını düşürmez', async () => {
    shelf = { ...leftOnShelf, quantity: 3, availableQuantity: 1 };
    let answerFirst;
    const answers = [new Promise((resolve) => (answerFirst = resolve))];
    axios.get.mockImplementation(async (url) => {
      if (url === '/api/warehouses') return { data: [MERKEZ] };
      if (url === '/api/stocks/warehouse/1') return answers.shift() || { data: [shelf] };
      return { data: [] };
    });
    axios.post.mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);

    const quantity = await quantityField();
    await waitFor(() => expect(quantity).toHaveAttribute('max', '3'));
    await act(async () => answerFirst({ data: [shelf] }));
    expect(quantity).toHaveValue(2);
    expect(quantity).toHaveAttribute('max', '3');
  });
});

/**
 * Kalan okunamayınca satırlar siparişteki tam adetle geliyordu; "Yeniden dene" uyarıyı kaldırıp
 * yanlış adedi bırakıyordu. Sipariş 3, çıkan 1 iken 3 adet daha yola çıkabiliyordu.
 */
describe('StockTransferModal kalan pay önce okunamadığında', () => {
  const LOAD_ERROR = /Siparişin ayrılmış ürünleri yüklenemedi/;
  const MISMATCH = /Siparişin kalanından farklı/;

  const openWithFailedAllowance = async () => {
    axios.post.mockRejectedValueOnce(new Error('ağ')).mockResolvedValue({ data: [remaining] });
    render(<StockTransferModal order={order} onClose={() => {}} />);
    expect(await screen.findByText(LOAD_ERROR)).toBeInTheDocument();
  };
  const retry = async () => {
    fireEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));
    await waitFor(() => expect(screen.queryByText(LOAD_ERROR)).not.toBeInTheDocument());
  };

  test('yeniden deneme eksik gelen adedi siparişin kalanına çıkarır', async () => {
    await openWithFailedAllowance();
    expect(await quantityField()).toHaveValue(1);
    await retry();
    const quantity = await quantityField();
    await waitFor(() => expect(quantity).toHaveAttribute('max', '2'));
    expect(quantity).toHaveValue(2);
    expect(screen.queryByText(MISMATCH)).not.toBeInTheDocument();
  });

  test('rafta serbest mal varken yeniden deneme fazla adedi siparişin kalanına indirir', async () => {
    shelf = { ...leftOnShelf, quantity: 9, availableQuantity: 7 };
    await openWithFailedAllowance();
    expect(await quantityField()).toHaveValue(3);
    await retry();
    const quantity = await quantityField();
    await waitFor(() => expect(quantity).toHaveAttribute('max', '9'));
    expect(quantity).toHaveValue(2);
    expect(screen.queryByText(MISMATCH)).not.toBeInTheDocument();
  });

  test('elle yazılan adet korunur, kalandan farklıysa uyarı düzeltilene dek durur', async () => {
    shelf = { ...leftOnShelf, quantity: 9, availableQuantity: 7 };
    await openWithFailedAllowance();
    fireEvent.change(await quantityField(), { target: { value: '4' } });
    await retry();
    const quantity = await quantityField();
    await waitFor(() => expect(quantity).toHaveAttribute('max', '9'));
    expect(quantity).toHaveValue(4);
    expect(screen.getByText(MISMATCH)).toHaveTextContent('Buzdolabı Y (listede 4, kalan 2)');

    fireEvent.change(quantity, { target: { value: '2' } });
    expect(screen.queryByText(MISMATCH)).not.toBeInTheDocument();
  });

  test('kullanıcının çıkardığı ürün geri eklenmez, eksik kaldığı yazar', async () => {
    await openWithFailedAllowance();
    const quantity = await quantityField();
    fireEvent.click(screen.getByRole('button', { name: 'Buzdolabı Y ürününü çıkar' }));
    await retry();
    expect(await screen.findByText(MISMATCH)).toHaveTextContent('Buzdolabı Y (listede 0, kalan 2)');
    expect(quantity).not.toBeInTheDocument();
  });

  test('siparişin tamamı çıkmışsa tam adetle gelen satır kaldırılır', async () => {
    await openWithFailedAllowance();
    const quantity = await quantityField();
    axios.post.mockResolvedValue({ data: [{ ...remaining, lines: [] }] });
    await retry();
    await waitFor(() => expect(quantity).not.toBeInTheDocument());
    expect(screen.getByText(/ayrılmış mal kalmamış/)).toBeInTheDocument();
  });

  test('yanıt gelene dek uyarı durur ve yeniden deneme kilitlenir', async () => {
    await openWithFailedAllowance();
    await quantityField();
    axios.post.mockReturnValue(new Promise(() => {}));
    fireEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));
    expect(await screen.findByRole('button', { name: 'Yükleniyor...' })).toBeDisabled();
    expect(screen.getByText(LOAD_ERROR)).toBeInTheDocument();
  });
});
