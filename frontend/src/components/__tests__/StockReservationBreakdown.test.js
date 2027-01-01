import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import StockReservationBreakdown from '../StockReservationBreakdown';

jest.mock('axios', () => ({ get: jest.fn() }));

/** Rezerve tek sayıydı; kimin tuttuğu görünmeyince sahipsiz rezerve de fark edilmiyordu. */

const breakdown = {
  reserved: 5,
  unexplained: 2,
  lines: [
    { source: 'ORDER', reference: 'ORD1', customerName: 'Ayşe Yılmaz', quantity: 1 },
    { source: 'SCHEDULED', reference: 'DCM-7', customerName: 'Mehmet Kaya', quantity: 1 },
    { source: 'IN_TRANSIT', reference: '#9', customerName: null, quantity: 1 },
  ],
};

describe('StockReservationBreakdown', () => {
  test('rezerveyi tutanları ve sahipsiz kalanı gösterir', async () => {
    axios.get.mockResolvedValue({ data: breakdown });
    render(<StockReservationBreakdown stockId={10} productName="Buzdolabı Y" onClose={() => {}} />);

    expect(await screen.findByRole('row', { name: /Sipariş ORD1 Ayşe Yılmaz 1/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /İleri tarihli çıkış DCM-7 Mehmet Kaya 1/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Yoldaki transfer #9 — 1/ })).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /Kaynağı bulunamadı.* 2$/ })).toBeInTheDocument();
    expect(axios.get).toHaveBeenCalledWith('/api/stocks/10/reservations');
  });

  test('hata boş dökümden ayrı görünür ve yeniden denenir', async () => {
    axios.get.mockRejectedValueOnce({ response: { data: { message: 'Stok bulunamadı' } } });
    axios.get.mockResolvedValue({ data: { reserved: 0, unexplained: 0, lines: [] } });
    render(<StockReservationBreakdown stockId={10} productName="Buzdolabı Y" onClose={() => {}} />);

    expect(await screen.findByText('Stok bulunamadı')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Tekrar Dene/ }));
    expect(await screen.findByText('Bu üründe ileri teslim satış yok')).toBeInTheDocument();
  });

  test('"Tekrar Dene" düğmesi kaybolunca odak pencerede kalır', async () => {
    axios.get.mockRejectedValueOnce(new Error('ağ'));
    axios.get.mockReturnValue(new Promise(() => {}));
    render(<StockReservationBreakdown stockId={10} productName="Buzdolabı Y" onClose={() => {}} />);
    const retry = await screen.findByRole('button', { name: /Tekrar Dene/ });
    retry.focus();
    fireEvent.click(retry);

    expect(retry).not.toBeInTheDocument();
    expect(screen.getByRole('dialog')).toHaveFocus();
  });

  test('Esc ile kapanır', async () => {
    axios.get.mockResolvedValue({ data: breakdown });
    const onClose = jest.fn();
    render(<StockReservationBreakdown stockId={10} productName="Buzdolabı Y" onClose={onClose} />);
    await screen.findByText('ORD1');
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});
