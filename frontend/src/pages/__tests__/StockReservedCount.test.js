import React from 'react';
import { configure, fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import axios from 'axios';
import Stock from '../Stock';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn(), put: jest.fn(), delete: jest.fn() }));

/**
 * Stok sayfasının yenilemesi bütün sayfayı yükleniyor ekranına çevirir ve açık pencereleri söker.
 * Rezerve dökümü bu yüzden hiçbir listeyi yenilemeden açılıp kapanmalı.
 */

const fridge = {
  id: 10,
  quantity: 3,
  reservedQuantity: 2,
  availableQuantity: 1,
  product: { id: 5, name: 'Buzdolabı Y', sku: 'BZ' },
  warehouse: { id: 1, name: 'Merkez' },
};
const oven = { ...fridge, id: 11, reservedQuantity: 0, product: { id: 6, name: 'Fırın X', sku: 'FR' } };

test('rezerve sayısına basınca döküm açılır, sayfa yenilenmez', async () => {
  configure({ asyncUtilTimeout: 4000 });
  localStorage.setItem('auth_role', 'ADMIN');
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/stocks/10/reservations') {
      return {
        data: {
          reserved: 2,
          unexplained: 0,
          lines: [{ source: 'ORDER', reference: 'ORD1', customerName: 'Ayşe Yılmaz', quantity: 2 }],
        },
      };
    }
    if (url === '/api/stocks') return { data: { content: [fridge, oven], totalPages: 1, totalElements: 2 } };
    return { data: { content: [], totalPages: 1, totalElements: 0 } };
  });
  render(
    <MemoryRouter>
      <Stock />
    </MemoryRouter>
  );

  const [reserved] = await screen.findAllByRole('button', { name: /Buzdolabı Y: 2 adet ileri teslim satış/ });
  expect(screen.queryByRole('button', { name: /Fırın X: .*ileri teslim satış/ })).not.toBeInTheDocument();
  const before = axios.get.mock.calls.length;
  fireEvent.click(reserved);
  expect(await screen.findByRole('row', { name: /Sipariş ORD1 Ayşe Yılmaz 2/ })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Kapat' }));

  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(axios.get.mock.calls.slice(before).map(([url]) => url)).toEqual(['/api/stocks/10/reservations']);
});
