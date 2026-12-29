import React from 'react';
import { fireEvent, render, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import StockShortagePanel from '../StockShortagePanel';

jest.mock('axios', () => ({ get: jest.fn() }));

/**
 * Tedarik edilecek mal ile kaydı eksik mal ayrı işlerdir. Sahibi ya da makbuzu bulunamayan satır
 * da listede kalmalı ve ne yapılacağını söylemeli; sessizce boş duran satır gözden kaçar.
 */

const washer = { id: 5, name: 'Çamaşır Makinesi X', sku: 'CM' };
const depot = { id: 1, name: 'Merkez' };
const need = (over) => ({
  stockId: 10,
  product: washer,
  warehouse: depot,
  missing: 2,
  earliestDelivery: '2099-01-05',
  holders: [
    { source: 'ORDER', reference: 'ORD1', customerName: 'Ayşe Yılmaz', quantity: 1 },
    { source: 'SCHEDULED', reference: 'MKB-7', customerName: 'Fatma Demir', quantity: 1 },
  ],
  consigned: 0,
  unexplained: 0,
  ...over,
});
const negative = (over) => ({
  stockId: 11,
  product: washer,
  warehouse: depot,
  missing: 3,
  receipts: [{ receiptNo: 'MKB-9', transferId: 90, quantity: 3, date: '2026-12-28' }],
  ...over,
});

const show = (view, items, props = {}) =>
  render(
    <StockShortagePanel
      view={view}
      list={{ items, total: items.length, page: 0, totalPages: 1, loading: false, error: '', ...props.list }}
      onPageChange={jest.fn()}
      onRetry={jest.fn()}
      onOpenShipment={jest.fn()}
      {...props.handlers}
    />
  );
const onlyRow = () => within(screen.getAllByRole('listitem')[0]);

test('tedarik satırı eksiği, tarihi ve bekleyenleri gösterir', () => {
  show('supply', [need()]);

  expect(onlyRow().getByText('Çamaşır Makinesi X')).toBeInTheDocument();
  expect(onlyRow().getByText(/Merkez/)).toBeInTheDocument();
  expect(onlyRow().getByText('2 eksik')).toBeInTheDocument();
  expect(onlyRow().getByText('05.01.2099')).toBeInTheDocument();
  expect(screen.getByText(/Sipariş ORD1/)).toHaveTextContent('Sipariş ORD1 · Ayşe Yılmaz · 1 adet');
  expect(screen.getByText(/İleri tarihli çıkış MKB-7/)).toHaveTextContent('Fatma Demir · 1 adet');
  expect(screen.queryByText(/Kaynağı bulunamadı/)).not.toBeInTheDocument();
  expect(screen.queryByText('Gecikmiş')).not.toBeInTheDocument();
});

test('teslim günü geçmiş satır gecikmiş, tarihsiz satır tarihsiz yazar', () => {
  show('supply', [need({ earliestDelivery: '2020-01-05' }), need({ stockId: 12, earliestDelivery: null })]);

  expect(screen.getByText('Gecikmiş')).toBeInTheDocument();
  expect(screen.getByText('Teslim tarihi yok')).toBeInTheDocument();
});

test('sahibi bulunamayan rezerve listede kalır ve ne yapılacağını söyler', () => {
  show('supply', [need({ holders: [], unexplained: 2, earliestDelivery: null })]);

  expect(screen.getByText('Kaynağı bulunamadı, rezerveyi kontrol edin')).toBeInTheDocument();
});

test('rezervenin bir kısmı sahipsizse adedi, emanete ayrılan varsa o da yazılır', () => {
  show('supply', [need({ unexplained: 4, consigned: 3 })]);

  expect(screen.getByText('4 adedin kaynağı bulunamadı, rezerveyi kontrol edin')).toBeInTheDocument();
  expect(screen.getByText('Emanete ayrılan: 3 adet')).toBeInTheDocument();
});

test('eksi satır makbuzunu gösterir, makbuz sevkiyatı açar, stok ekle satırı eksi miktarıyla verir', () => {
  const onAddStock = jest.fn();
  const onOpenShipment = jest.fn();
  show('negative', [negative()], { handlers: { onAddStock, onOpenShipment, onShowMovements: jest.fn() } });

  expect(
    screen.getByText(/Bu mallar çıkmış ama girişi ya da sayımı eksik\. Önce giriş fişini kontrol edin\./)
  ).toBeInTheDocument();
  expect(screen.getByText('28.12.2026 · 3 eksik')).toBeInTheDocument();
  expect(screen.queryByText(/makbuzu bulunamadı/)).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'MKB-9' }));
  expect(onOpenShipment).toHaveBeenCalledWith(90);
  fireEvent.click(screen.getByRole('button', { name: 'Çamaşır Makinesi X için stok ekle' }));
  expect(onAddStock).toHaveBeenCalledWith({ id: 11, product: washer, warehouse: depot, quantity: -3 });
});

test('makbuz bulunamazsa ya da eksiğin tamamını açıklamazsa stok hareketleri açılır', () => {
  const onShowMovements = jest.fn();
  show(
    'negative',
    [
      negative({ receipts: [] }),
      negative({
        stockId: 12,
        receipts: [{ receiptNo: null, transferId: 91, quantity: 1, date: '2026-12-28' }],
      }),
    ],
    { handlers: { onShowMovements } }
  );

  expect(screen.getByText('Makbuz bulunamadı.')).toBeInTheDocument();
  expect(screen.getByText('2 adedin makbuzu bulunamadı.')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Sevkiyat #91' })).toBeInTheDocument();
  fireEvent.click(screen.getAllByRole('button', { name: 'Stok hareketleri' })[1]);
  expect(onShowMovements).toHaveBeenCalledWith(12);
});

test('makbuz eksiği karşılasa da stok hareketleri açılabilir', () => {
  const onShowMovements = jest.fn();
  show('negative', [negative()], { handlers: { onShowMovements } });

  fireEvent.click(screen.getByRole('button', { name: 'Stok hareketleri' }));
  expect(onShowMovements).toHaveBeenCalledWith(11);
});

test('makbuz eksiği karşılıyorsa hareketlere giremeyene bildirim istenmez', () => {
  show('negative', [negative()]);

  expect(screen.queryByText(/Yöneticiye bildirin/)).not.toBeInTheDocument();
});

test('yetkisi olmayan stok ekleyemez, hareketlere giremez', () => {
  show('negative', [negative({ receipts: [] })]);

  expect(screen.queryByRole('button', { name: /stok ekle/ })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Stok hareketleri' })).not.toBeInTheDocument();
  expect(screen.getByText(/Yöneticiye bildirin/)).toBeInTheDocument();
});

test('boş liste ile yüklenemeyen liste ayrı görünür', () => {
  const onRetry = jest.fn();
  const { unmount } = show('supply', []);
  expect(screen.getByText('Tedarik edilecek ürün yok')).toBeInTheDocument();
  unmount();

  show('negative', [], { list: { error: 'Sunucu yanıt vermedi' }, handlers: { onRetry } });
  expect(screen.queryByText('Eksi stokta ürün yok')).not.toBeInTheDocument();
  expect(screen.getByText('Sunucu yanıt vermedi')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /Tekrar Dene/ }));
  expect(onRetry).toHaveBeenCalled();
});

test('liste sayfalıysa toplam yazılır ve öbür sayfaya geçilir', () => {
  const onPageChange = jest.fn();
  show('supply', [need()], { list: { total: 51, totalPages: 2 }, handlers: { onPageChange } });

  expect(screen.getByText('Gösterilen kayıt: 1/51')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: 'Sonraki sayfa' }));
  expect(onPageChange).toHaveBeenCalledWith(1);
});
