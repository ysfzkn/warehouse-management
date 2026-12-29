import React from 'react';
import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import StockModal from '../StockModal';
import StockSettingsModal from '../StockSettingsModal';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), put: jest.fn(), delete: jest.fn() }));

/**
 * Eksideki satır "Düşük Stok" değil "Stok Dışı"dır. Emanet alanının üst sınırı stok miktarıydı;
 * eksideki satırda bu sınır 0'ın altına iner, tarayıcı formu göndermez ve not kaydedilemezdi.
 */

const negative = {
  id: 10,
  quantity: -3,
  reservedQuantity: 0,
  consignedQuantity: 1,
  availableQuantity: -4,
  minStockLevel: 2,
  product: { id: 5, name: 'Buzdolabı Y', sku: 'BZ', category: { name: 'Beyaz Eşya' } },
  warehouse: { id: 1, name: 'Merkez' },
};

test('eksideki satır depo listesinde stok dışı görünür', async () => {
  axios.get.mockResolvedValue({ data: [negative] });
  render(<StockModal warehouse={negative.warehouse} onClose={jest.fn()} />);

  expect((await screen.findAllByText('Stok Dışı')).length).toBeGreaterThan(0);
  expect(screen.queryByText('Düşük Stok')).not.toBeInTheDocument();
});

test('eksideki satırın ayar formu gönderilebilir', () => {
  render(<StockSettingsModal stock={negative} onSuccess={jest.fn()} onClose={jest.fn()} />);

  expect(screen.getByLabelText(/Emanet Miktarı/)).toBeValid();
});
