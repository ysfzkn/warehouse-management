import React from 'react';
import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import axios from 'axios';
import AuditTimelineModal from '../AuditTimelineModal';

jest.mock('axios', () => ({ get: jest.fn() }));

/**
 * Sipariş teslimi stoğu düşürür ama denetim kaydı değil stok olayı yazar. Pencere yalnızca denetim
 * kaydını okuyunca, makbuzu olmayan eksiğin asıl nedeni hiç görünmüyordu.
 */

const additions = [
  {
    id: 4,
    action: 'STOCK_REMOVE',
    username: 'ayse',
    createdAt: '2026-12-28T10:00:00',
    details: 'Stok transfer yoluyla azaltıldı: -5 adet → Yeni=-3 | Transfer #9 - A | Depo=Merkez, Ürün=Fırın',
  },
];
const delivery = {
  id: 4,
  stockId: 11,
  eventType: 'QUANTITY_CHANGED',
  oldValue: -3,
  newValue: -5,
  sourceDetail: 'Sipariş #ORD1 teslim edildi (2 adet)',
  orderNumber: 'ORD1',
  createdAt: '2026-12-29T09:00:00.5',
};

const open = (entityType, events = async () => ({ data: { content: [delivery] } })) => {
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/audit') return { data: additions };
    if (url === '/api/admin/stock-events') return events();
    return { data: null };
  });
  return render(
    <MemoryRouter>
      <AuditTimelineModal entityType={entityType} entityId={11} onClose={jest.fn()} />
    </MemoryRouter>
  );
};

beforeEach(() => jest.clearAllMocks());

test('stoğu eksiye düşüren sipariş teslimi hareketlerin başında görünür', async () => {
  open('Stock');

  expect(await screen.findByText(/Sipariş #ORD1 teslim edildi \(2 adet\)/)).toHaveTextContent(
    'Stok: -3 → -5'
  );
  const badges = screen.getAllByText('Stok Azaltma');
  expect(badges).toHaveLength(2);
  expect(screen.getByText('Toplam 2 hareket')).toBeInTheDocument();
  expect(
    screen.getByText(/ORD1 teslim/).compareDocumentPosition(screen.getByText('5 adet', { exact: false }))
  ).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
  expect(axios.get).toHaveBeenCalledWith('/api/admin/stock-events', {
    params: { stockId: 11, eventType: 'QUANTITY_CHANGED', size: 500 },
  });
});

test('çıkıştan sonraki eksi miktar yazılır', async () => {
  open('Stock');

  expect(await screen.findByText('Yeni Miktar')).toBeInTheDocument();
  expect(screen.getByText('-3')).toBeInTheDocument();
});

test('stok olayları okunamazsa eksik liste tam gibi gösterilmez', async () => {
  open('Stock', async () => {
    throw new Error('500');
  });

  expect(await screen.findByText('Hareket geçmişi yüklenirken hata oluştu')).toBeInTheDocument();
  expect(screen.queryByText('Stok Azaltma')).not.toBeInTheDocument();
});

test('sevkiyatın geçmişi stok olaylarına bakmaz', async () => {
  open('StockTransfer');

  expect(await screen.findByText('Toplam 1 hareket')).toBeInTheDocument();
  expect(axios.get).not.toHaveBeenCalledWith('/api/admin/stock-events', expect.anything());
});
