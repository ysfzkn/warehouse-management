import React from 'react';
import { configure, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import ServiceHandoverModal from '../ServiceHandoverModal';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn() }));

/**
 * Elle yazılan fiş sisteme girilene kadar stok başka yoldan düzelmiş olabiliyor: depocu elle
 * düşüyor ya da sipariş panelden teslim ediliyor. Form fişi bugünün çıkışı gibi kaydederse aynı mal
 * stoktan ikinci kez düşer.
 */

const SUGGESTIONS = '/api/stock-transfers/order-suggestions';
const CORRECTIONS = '/api/stock-transfers/slip-corrections';
const HANDOVER = '/api/stock-transfers/service-handover';
const SLIP_DATE = '2026-12-20T14:30';
const MERKEZ = { id: 1, name: 'Merkez' };
const EMANET = { id: 1, name: 'Emanet', warehouseType: 'EMANET_DEPO' };
const DELIVERED_REASON = 'Bu sipariş teslim edilirken stoktan düşmüştü.';
const RECEIPT = { receipt: { receiptNo: 'DCM-1' }, transfer: { id: 77 } };

const washer = {
  id: 12,
  quantity: 3,
  reservedQuantity: 0,
  product: { id: 7, name: 'Çamaşır Makinesi X', sku: 'CM' },
  warehouse: MERKEZ,
};
const fridge = {
  id: 10,
  quantity: 0,
  reservedQuantity: 0,
  product: { id: 5, name: 'Buzdolabı Y', sku: 'BZ' },
  warehouse: MERKEZ,
};

const correction = (extra) => ({
  productId: 7,
  at: '2026-12-22T09:15:00',
  by: 'ayşe',
  oldQuantity: 5,
  newQuantity: 3,
  change: -2,
  ...extra,
});
const deliveredOrder = (extra) => ({
  orderId: 4,
  orderNumber: 'ORD4',
  customerName: 'Ayşe Yılmaz',
  status: 'DELIVERED',
  phoneMatches: false,
  linkable: true,
  blockReason: null,
  lines: [
    { productId: 5, productName: 'Buzdolabı Y', remaining: 2, warehouseName: 'Merkez', deductedByOrder: 2 },
  ],
  ...extra,
});

let warehouses;
let stocks;
let suggest;
let corrections;
let handOver;

beforeEach(() => {
  configure({ asyncUtilTimeout: 4000 });
  jest.clearAllMocks();
  warehouses = [MERKEZ];
  stocks = [washer, fridge];
  suggest = () => [];
  corrections = () => [];
  handOver = () => RECEIPT;
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/warehouses') return { data: warehouses };
    if (url === '/api/stocks/warehouse/1') return { data: stocks };
    return { data: [] };
  });
  axios.post.mockImplementation(async (url, body) => {
    if (url === SUGGESTIONS) return { data: await suggest(body) };
    if (url === CORRECTIONS) return { data: await corrections(body) };
    if (url === HANDOVER) return { data: await handOver(body) };
    throw new Error(`beklenmeyen istek: ${url}`);
  });
});

const refuse = (status, errorCode, message, extra) => {
  throw Object.assign(new Error(message), { response: { status, data: { errorCode, message, ...extra } } });
};
const calls = (url) => axios.post.mock.calls.filter(([called]) => called === url).map(([, body]) => body);
const lastSaved = () => calls(HANDOVER)[calls(HANDOVER).length - 1];
const save = () => fireEvent.click(screen.getByRole('button', { name: /Çıkışı Kaydet/ }));
const slipBox = () => screen.getByRole('checkbox', { name: 'Bu çıkış için elle fiş yazılmıştı' });
const exitDate = () => screen.getByLabelText(/^Çıkış Tarihi/);
const slipNo = () => screen.getByLabelText(/^Fiş No/);
const later = () => screen.getByRole('button', { name: /İleri tarihli teslimat/ });
const deduct = () => screen.findByRole('radio', { name: 'Stoktan düş' });
const recordOnly = () => screen.findByRole('radio', { name: 'Stok zaten düzeltilmiş, yalnızca makbuza yaz' });
const idle = () => waitFor(() => expect(screen.getByRole('button', { name: /Çıkışı Kaydet/ })).toBeEnabled());
const add = async (name, quantity) => {
  fireEvent.click(await screen.findByRole('radio', { name }));
  fireEvent.change(screen.getByLabelText('Adet'), { target: { value: String(quantity) } });
  fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
};

const openForm = async () => {
  render(<ServiceHandoverModal onClose={() => {}} />);
  fireEvent.change(await screen.findByLabelText(/Adı Soyadı/), { target: { value: 'Ayşe Yılmaz' } });
  fireEvent.change(screen.getByLabelText(/^Adres/), { target: { value: 'Niğde' } });
  fireEvent.change(screen.getByLabelText(/^Telefon/), { target: { value: '555 987 65 43' } });
};
const openSlip = async (name = 'Çamaşır Makinesi X', quantity = 2) => {
  await openForm();
  fireEvent.click(slipBox());
  fireEvent.change(slipNo(), { target: { value: 'A-12' } });
  fireEvent.change(exitDate(), { target: { value: SLIP_DATE } });
  await add(name, quantity);
};
const linkDelivered = async () => fireEvent.click(await screen.findByRole('radio', { name: /ORD4/ }));

describe('Elle fiş kutusu', () => {
  test('fiş işaretlenince tarih boşalır ve ileri tarihli seçenek kapanır', async () => {
    await openForm();
    fireEvent.click(later());
    fireEvent.click(slipBox());

    expect(exitDate()).toHaveValue('');
    expect(later()).toBeDisabled();
    expect(later()).toHaveAttribute('aria-pressed', 'false');
    expect(screen.queryByText(/Planlanan Teslim Tarihi/)).not.toBeInTheDocument();
    expect(screen.getByText('Farklı koçanlarda aynı numara varsa seriyi de yazın.')).toBeInTheDocument();
  });

  test('işaret kaldırılınca bugünkü davranış döner', async () => {
    corrections = () => [correction()];
    await openSlip();
    fireEvent.click(await recordOnly());
    fireEvent.click(slipBox());

    expect(exitDate()).not.toHaveValue('');
    expect(later()).toBeEnabled();
    expect(screen.queryByLabelText(/^Fiş No/)).not.toBeInTheDocument();
    expect(screen.queryByText(/stok elle değişmiş/)).not.toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved().paperSlipNo).toBeNull();
    expect(lastSaved().items).toEqual([{ stockId: 12, productId: 7, quantity: 2 }]);
    expect(calls(SUGGESTIONS).pop().includeDelivered).toBeFalsy();
  });

  test('numarasız ya da tarihsiz fiş gönderilmez, yazılanlar durur', async () => {
    await openForm();
    fireEvent.click(slipBox());
    await add('Çamaşır Makinesi X', 2);
    save();

    expect(await screen.findByText('Fiş numarasını yazın.')).toBeInTheDocument();
    expect(screen.getByText('Fişteki çıkış tarihini ve saatini girin.')).toBeInTheDocument();
    fireEvent.change(slipNo(), { target: { value: ' - ' } });
    fireEvent.change(exitDate(), { target: { value: '2999-01-01T10:00' } });
    // Tarayıcı, üst sınırı aşan tarihi kendisi durdurur; kural yine de formda denenir.
    fireEvent.submit(exitDate().form);

    expect(screen.getByText('Fiş numarası en az bir harf ya da rakam içermeli.')).toBeInTheDocument();
    expect(screen.getByText('Fişteki çıkış tarihi gelecekte olamaz.')).toBeInTheDocument();
    expect(calls(HANDOVER)).toHaveLength(0);
    expect(screen.getByRole('button', { name: 'Kaldır' })).toBeInTheDocument();
  });

  test('fiş numarası ve fişteki tarih gönderilir', async () => {
    await openSlip();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved()).toMatchObject({
      paperSlipNo: 'A-12',
      handedOverAt: `${SLIP_DATE}:00`,
      scheduledDeliveryAt: null,
    });
  });

  test('daha önce girilmiş fişin nedeni fiş no alanında yazar', async () => {
    const message = '"A-12" numaralı fiş bu depo için zaten girilmiş: DCM-7, 20.12.2026, Mehmet Kaya.';
    handOver = () => refuse(409, 'TRANSFER_012', message);
    await openSlip();
    save();

    await waitFor(() => expect(slipNo()).toHaveAccessibleDescription(expect.stringContaining('DCM-7')));
    expect(slipNo()).toBeInvalid();
    fireEvent.change(slipNo(), { target: { value: 'B-12' } });
    expect(slipNo()).toBeValid();
  });
});

describe('Fiş tarihinden sonra elle düzeltilmiş stok', () => {
  test('ara düzeltme varken seçim yapılmadan kaydedilemez', async () => {
    corrections = () => [correction()];
    await openSlip();
    expect(await screen.findByText(/stok elle değişmiş/)).toHaveTextContent(
      'Fiş tarihinden sonra stok elle değişmiş: 22.12 Salı, 5 → 3 (ayşe)'
    );
    save();

    expect(await screen.findByText(/Stoğu elle değişmiş ürünlerde/)).toBeInTheDocument();
    await idle();
    expect(calls(HANDOVER)).toHaveLength(0);
    fireEvent.click(await deduct());
    save();
    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved().items).toEqual([{ stockId: 12, productId: 7, quantity: 2, stockDecision: 'DEDUCT' }]);
  });

  test('hazır seçim yoktur', async () => {
    corrections = () => [correction()];
    await openSlip();

    expect(await deduct()).not.toBeChecked();
    expect(await recordOnly()).not.toBeChecked();
    expect(await deduct()).toBeEnabled();
  });

  test('düzeltmeler fişin tarihi ve deposuyla sorulur', async () => {
    await openSlip();
    await waitFor(() =>
      expect(calls(CORRECTIONS).pop()).toEqual({
        warehouseId: 1,
        handedOverAt: `${SLIP_DATE}:00`,
        productIds: [7],
      })
    );
  });

  test('miktarı ayrı tutulmamış eski kayıtta yalnızca değişen adet yazar', async () => {
    corrections = () => [correction({ oldQuantity: null, newQuantity: null })];
    await openSlip();
    expect(await screen.findByText(/stok elle değişmiş/)).toHaveTextContent('22.12 Salı, −2 adet (ayşe)');
  });

  test('yalnızca makbuza yazılan kalem için eksik uyarısı çıkmaz', async () => {
    corrections = () => [correction()];
    await openSlip('Çamaşır Makinesi X', 5);
    expect(await screen.findByText(/2 eksik/)).toBeInTheDocument();
    expect(screen.getByRole('row', { name: /CM -2$/ })).toBeInTheDocument();
    fireEvent.click(await recordOnly());
    expect(screen.queryByText(/2 eksik/)).not.toBeInTheDocument();
    // Raftaki 3 adet başka bir çıkışa açık kalır.
    expect(screen.getByRole('row', { name: /CM 3$/ })).toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved().items[0].stockDecision).toBe('RECORD_ONLY');
  });

  test('seçimden sonra stok yeniden düzeltildiyse eski seçim gönderilmez', async () => {
    let known = [correction()];
    corrections = () => known;
    await openSlip();
    fireEvent.click(await deduct());
    known = [correction(), correction({ at: '2026-12-23T10:00:00', oldQuantity: 3, newQuantity: 1 })];
    save();

    expect(await screen.findByText(/3 → 1/)).toBeInTheDocument();
    await idle();
    expect(await deduct()).not.toBeChecked();
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('düzeltmeler okunamazsa söylenir; sunucu seçim isterse sorulur', async () => {
    let broken = true;
    corrections = () => (broken ? refuse(500, 'X', 'patladı') : [correction()]);
    handOver = (body) => {
      broken = false;
      return body.items[0].stockDecision
        ? RECEIPT
        : refuse(409, 'TRANSFER_013', 'Fiş tarihinden sonra stoğu elle değiştirilmiş ürün var.');
    };
    await openSlip();
    expect(await screen.findByText(/Stok düzeltmeleri yüklenemedi/)).toBeInTheDocument();
    save();

    expect(await screen.findByText(/Fiş tarihinden sonra stoğu elle değiştirilmiş/)).toBeInTheDocument();
    fireEvent.click(await recordOnly());
    await idle();
    save();
    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
  });
});

describe('Emanet depoda elle fiş', () => {
  const consigned = (quantity) => ({ ...washer, quantity, warehouse: EMANET });
  const removedByHand = () => [correction({ oldQuantity: 2, newQuantity: 0 })];
  const limit = () => screen.queryByText(/Emanet depodan en fazla 0 adet çıkabilir/);

  beforeEach(() => {
    warehouses = [EMANET];
    stocks = [consigned(0)];
  });

  test('malı elle düşülmüş ürün fişe eklenir ve yalnızca makbuza yazılır', async () => {
    corrections = removedByHand;
    await openSlip();
    fireEvent.click(await recordOnly());
    expect(limit()).not.toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved().items).toEqual([
      { stockId: 12, productId: 7, quantity: 2, stockDecision: 'RECORD_ONLY' },
    ]);
  });

  test('stoktan düşecek kalem satırda kalanı aşıyorsa kaydedilmez', async () => {
    corrections = removedByHand;
    await openSlip();
    fireEvent.click(await deduct());
    save();

    expect(await screen.findByText(/satırda kalandan fazla adet düşülemez/)).toBeInTheDocument();
    await idle();
    expect(limit()).toBeInTheDocument();
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('sınır kaydederken güncel stokla aranır; mal gelmişse kayıt durmaz', async () => {
    await openSlip();
    stocks = [consigned(2)];
    save();
    await screen.findByText(/satırda kalandan fazla adet düşülemez/);
    await waitFor(() => expect(limit()).not.toBeInTheDocument());
    await idle();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
  });

  test('fiş kutusu kaldırılınca sınırı aşan kalem kaydedilmez', async () => {
    corrections = removedByHand;
    await openSlip();
    fireEvent.click(await recordOnly());
    fireEvent.click(slipBox());
    save();

    expect(await screen.findByText(/satırda kalandan fazla adet düşülemez/)).toBeInTheDocument();
    await idle();
    expect(calls(HANDOVER)).toHaveLength(0);
  });
});

describe('Fişin siparişi zaten teslim edildiyse', () => {
  test('teslim edilmiş siparişler yalnızca elle fişte istenir', async () => {
    suggest = (body) => (body.includeDelivered ? [deliveredOrder()] : []);
    await openForm();
    await add('Buzdolabı Y', 2);
    await waitFor(() => expect(calls(SUGGESTIONS)).toHaveLength(1));
    expect(screen.queryByRole('radio', { name: /ORD4/ })).not.toBeInTheDocument();
    fireEvent.click(slipBox());

    expect(await screen.findByRole('radio', { name: /ORD4.*teslim edilmiş/ })).toBeInTheDocument();
    expect(calls(SUGGESTIONS).pop()).toMatchObject({ includeDelivered: true });
    expect(screen.getByText('Bu ürünlerin siparişleri')).toBeInTheDocument();
  });

  test('teslim edilmiş siparişte yalnızca makbuza yaz seçili gelir', async () => {
    suggest = () => [deliveredOrder()];
    await openSlip('Buzdolabı Y', 2);
    expect(screen.getByText(/2 eksik/)).toBeInTheDocument();
    await linkDelivered();

    expect(await screen.findByText(DELIVERED_REASON)).toBeInTheDocument();
    const choice = await screen.findByRole('radio', { name: 'Yalnızca makbuza yaz' });
    expect(choice).toBeChecked();
    expect(choice).toBeDisabled();
    expect(await deduct()).toBeDisabled();
    expect(screen.queryByText(/2 eksik/)).not.toBeInTheDocument();
    save();
    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved()).toMatchObject({
      orderId: 4,
      items: [{ stockId: 10, productId: 5, quantity: 2, stockDecision: 'RECORD_ONLY' }],
    });
  });

  test('siparişten fazlası için stok sorusu ve eksik uyarısı sürer', async () => {
    suggest = () => [deliveredOrder()];
    corrections = () => [correction({ productId: 5, oldQuantity: 1, newQuantity: 0 })];
    await openSlip('Buzdolabı Y', 3);
    await linkDelivered();

    expect(
      await screen.findByText(
        '2 adedi bu sipariş teslim edilirken stoktan düşmüştü. Kalan 1 adet için seçin.'
      )
    ).toBeInTheDocument();
    expect(await deduct()).toBeEnabled();
    expect(await deduct()).not.toBeChecked();
    expect(screen.getByText(/kullanılabilir 0, 1 eksik/)).toBeInTheDocument();
  });

  test('geri gelip yeniden ayrılmış mal, düşmüş sayılmaz', async () => {
    const [line] = deliveredOrder().lines;
    suggest = () => [deliveredOrder({ lines: [{ ...line, deductedByOrder: 0 }] })];
    stocks = [{ ...fridge, quantity: 2, reservedQuantity: 2 }];
    await openSlip('Buzdolabı Y', 2);
    await linkDelivered();
    await waitFor(() => expect(screen.queryByText(/eksik/)).not.toBeInTheDocument());
    expect(screen.queryByText(DELIVERED_REASON)).not.toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(lastSaved().items[0].stockDecision).toBeNull();
  });

  test('emanet depoda, teslimde düşmüş mal da fişe eklenebilir', async () => {
    warehouses = [EMANET];
    stocks = [{ ...fridge, warehouse: EMANET }];
    suggest = () => [deliveredOrder()];
    await openForm();
    fireEvent.click(slipBox());
    fireEvent.click(await screen.findByRole('radio', { name: 'Buzdolabı Y' }));
    await linkDelivered();
    await add('Buzdolabı Y', 2);

    expect(await screen.findByText(DELIVERED_REASON)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Kaldır' })).toBeInTheDocument();
  });

  test('kutu kaldırılınca teslim edilmiş siparişin bağlantısı düşer', async () => {
    suggest = (body) => (body.includeDelivered ? [deliveredOrder()] : []);
    await openSlip('Buzdolabı Y', 1);
    await linkDelivered();
    fireEvent.click(slipBox());

    expect(await screen.findByText(/Seçtiğiniz sipariş artık bu makbuza uymuyor/)).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: /ORD4/ })).not.toBeInTheDocument();
  });
});

test('sipariş, stok ve eksik soruları art arda gelirse hiçbir seçim kaybolmaz', async () => {
  let known = [];
  corrections = () => known;
  handOver = (body) => {
    if (!body.orderLinkDeclined)
      return refuse(409, 'TRANSFER_011', 'Bu müşterinin teslim edilmiş siparişi var.');
    if (!body.items[0].stockDecision) {
      known = [correction()];
      return refuse(409, 'TRANSFER_013', 'Fiş tarihinden sonra stoğu elle değiştirilmiş ürün var.');
    }
    if (body.acknowledgedShortages.length === 0) {
      return refuse(409, 'STOCK_006', 'Stok yetmiyor.', {
        shortages: [
          {
            stockId: 12,
            productId: 7,
            productName: 'Çamaşır Makinesi X',
            warehouseName: 'Merkez',
            available: 3,
            requested: 4,
            shortage: 1,
            onShelf: 3,
          },
        ],
      });
    }
    return RECEIPT;
  };
  await openSlip('Çamaşır Makinesi X', 4);
  save();
  expect(await screen.findByText('Bu müşterinin teslim edilmiş siparişi var.')).toBeInTheDocument();
  await idle();
  fireEvent.click(await screen.findByRole('radio', { name: 'Siparişe bağlama' }));
  save();
  expect(await screen.findByText(/Fiş tarihinden sonra stoğu elle değiştirilmiş/)).toBeInTheDocument();
  await idle();
  fireEvent.click(await deduct());
  save();
  const dialog = await screen.findByRole('dialog', { name: /Stok yetmiyor/ });
  fireEvent.click(within(dialog).getByRole('button', { name: 'Eksiğe düşerek kaydet' }));

  expect(await screen.findByText('DCM-1')).toBeInTheDocument();
  expect(lastSaved()).toMatchObject({
    paperSlipNo: 'A-12',
    handedOverAt: `${SLIP_DATE}:00`,
    customerFullName: 'Ayşe Yılmaz',
    orderLinkDeclined: true,
    acknowledgedShortages: [{ productId: 7, quantity: 1 }],
    items: [{ stockId: 12, productId: 7, quantity: 4, stockDecision: 'DEDUCT' }],
  });
});
