import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import DeliveryReceiptPanel from '../DeliveryReceiptPanel';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), put: jest.fn(), delete: jest.fn() }));

/**
 * İleri tarihli teslimat stok yetmeyince kapatılamıyordu; mal müşterideyken kayıt açık kalıyordu.
 */

const COMPLETE = '/api/admin/stock-transfers/77/scheduled-delivery/complete';
const transfer = { id: 77, status: 'IN_TRANSIT', scheduledDeliveryAt: '2026-12-30T10:00:00' };
const receipt = { id: 70, kind: 'SERVICE_HANDOVER', status: 'ISSUED', receiptNo: 'DCM-7', items: [] };

const shortage = {
  stockId: 10,
  productId: 5,
  productName: 'Buzdolabı Y',
  warehouseName: 'Merkez',
  available: 0,
  requested: 2,
  shortage: 2,
  onShelf: 2,
  blockedByConsignment: false,
};
const answer = (status, data) => Object.assign(new Error('ret'), { response: { status, data } });
const ask = () => answer(409, { errorCode: 'STOCK_006', shortages: [shortage] });

let onTransferChanged;

beforeEach(() => {
  jest.clearAllMocks();
  onTransferChanged = jest.fn();
  axios.get.mockResolvedValue({ status: 200, data: receipt });
});

const receiver = () => screen.getByPlaceholderText('Makbuzu imzalayan kişi');
const complete = () => fireEvent.click(screen.getByRole('button', { name: /Teslimatı Kaydet/ }));
const confirm = () => fireEvent.click(screen.getByRole('button', { name: 'Eksiğe düşerek kaydet' }));
const dialog = () => screen.findByRole('dialog', { name: /Stok yetmiyor/ });
const openCompleteForm = async () => {
  render(<DeliveryReceiptPanel transfer={transfer} onTransferChanged={onTransferChanged} />);
  await screen.findByText('DCM-7');
  fireEvent.click(screen.getByRole('button', { name: /Teslimatı Tamamla/ }));
  fireEvent.change(receiver(), { target: { value: 'Mehmet Kaya' } });
};

describe('DeliveryReceiptPanel teslimatı tamamlama', () => {
  test('eksik sorulur, onayla teslimat kapanır', async () => {
    const closed = { ...transfer, status: 'COMPLETED' };
    axios.post.mockRejectedValueOnce(ask()).mockResolvedValueOnce({ data: { receipt, transfer: closed } });
    await openCompleteForm();
    complete();
    expect(await dialog()).toHaveTextContent('kullanılabilir 0, çıkan 2');
    expect(screen.queryByText('İşlem tamamlanamadı.')).not.toBeInTheDocument();
    confirm();

    expect(await screen.findByText(/Teslimat tamamlandı/)).toBeInTheDocument();
    expect(onTransferChanged).toHaveBeenCalledWith(closed);
    expect(screen.queryByRole('dialog', { name: /Stok yetmiyor/ })).not.toBeInTheDocument();
    expect(axios.post.mock.calls.map(([url, body]) => [url, body.acknowledgedShortages])).toEqual([
      [COMPLETE, []],
      [COMPLETE, [{ productId: 5, quantity: 2 }]],
    ]);
  });

  test('"Geri dön" yazılanları korur', async () => {
    axios.post.mockRejectedValue(ask());
    await openCompleteForm();
    complete();
    await dialog();
    fireEvent.click(screen.getByRole('button', { name: 'Geri dön' }));

    expect(receiver()).toHaveValue('Mehmet Kaya');
    expect(screen.getByRole('button', { name: /Teslimatı Kaydet/ })).toHaveFocus();
    expect(onTransferChanged).not.toHaveBeenCalled();
  });

  test('onaylı kayıt başka nedenle reddedilirse soru kapanır, neden görünür', async () => {
    axios.post
      .mockRejectedValueOnce(ask())
      .mockRejectedValueOnce(answer(400, { message: 'Bu teslimat zaten tamamlanmış.' }));
    await openCompleteForm();
    complete();
    await dialog();
    confirm();

    expect(await screen.findByText('Bu teslimat zaten tamamlanmış.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: /Stok yetmiyor/ })).not.toBeInTheDocument();
    expect(receiver()).toHaveValue('Mehmet Kaya');
  });

  test('kaydederken alanlar kilitlenir', async () => {
    axios.post.mockReturnValue(new Promise(() => {}));
    await openCompleteForm();
    complete();
    expect(receiver()).toBeDisabled();
  });
});

describe('DeliveryReceiptPanel elle fiş', () => {
  const show = async (extra) => {
    axios.get.mockResolvedValue({ status: 200, data: { ...receipt, paperSlipNo: 'A-12' } });
    render(<DeliveryReceiptPanel transfer={{ id: 77, status: 'COMPLETED', ...extra }} isAdmin />);
    await screen.findByText('DCM-7');
  };

  test('fiş no makbuz ayrıntısında yazar', async () => {
    await show();
    expect(screen.getByText('Elle Fiş No')).toBeInTheDocument();
    expect(screen.getByText('A-12')).toBeInTheDocument();
  });

  test('iadesi olan makbuzun fiş nosu düzeltilebilir', async () => {
    await show({ returnedQuantity: 1 });
    expect(screen.getByRole('button', { name: /İçeriği Düzenle/ })).toBeEnabled();
    expect(screen.queryByText(/İçerik düzenlenemez/)).not.toBeInTheDocument();
  });

  test('ileri tarihli makbuzda iade düzenlemeyi kapatır', async () => {
    await show({ returnedQuantity: 1, scheduledDeliveryAt: '2026-12-20T10:00:00' });
    expect(screen.getByRole('button', { name: /İçeriği Düzenle/ })).toBeDisabled();
  });
});
