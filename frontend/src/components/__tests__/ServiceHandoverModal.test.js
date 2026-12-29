import React from 'react';
import { configure, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import ServiceHandoverModal from '../ServiceHandoverModal';

jest.mock('axios', () => ({ get: jest.fn(), post: jest.fn() }));

/**
 * Müşterinin siparişi için ayrılan mal makbuzu engelliyordu; engellemediğinde de stok hem
 * makbuzda hem sipariş tesliminde düşüyordu. Form siparişi sormalı, verilen karar dayandığı
 * telefon ya da ürün değişince gözden geçirilmeli ve yazılanlar hiçbir yanıtta kaybolmamalı.
 */

const SUGGESTIONS = '/api/stock-transfers/order-suggestions';
const HANDOVER = '/api/stock-transfers/service-handover';
const AYSE_PHONE = '555 987 65 43';
const OTHER_PHONE = '555 111 22 33';
const MERKEZ = { id: 1, name: 'Merkez' };

const fridge = {
  id: 10,
  quantity: 1,
  reservedQuantity: 1,
  product: { id: 5, name: 'Buzdolabı Y', sku: 'BZ' },
  warehouse: MERKEZ,
};
const oven = {
  id: 11,
  quantity: 4,
  reservedQuantity: 0,
  product: { id: 6, name: 'Fırın X', sku: 'FR' },
  warehouse: MERKEZ,
};

const suggestion = (orderId, extra) => ({
  orderId,
  orderNumber: `ORD${orderId}`,
  customerName: 'Ayşe Yılmaz',
  phoneMatches: false,
  linkable: true,
  blockReason: null,
  lines: [{ productId: 5, productName: 'Buzdolabı Y', remaining: 1, warehouseName: 'Merkez' }],
  ...extra,
});

const washer = {
  id: 12,
  quantity: -3,
  reservedQuantity: 0,
  product: { id: 7, name: 'Çamaşır Makinesi X', sku: 'CM' },
  warehouse: MERKEZ,
};

let suggest;
let handOver;
let warehouses;
let stocks;
let findProducts;

beforeEach(() => {
  configure({ asyncUtilTimeout: 4000 });
  jest.clearAllMocks();
  suggest = () => [];
  warehouses = [MERKEZ];
  stocks = () => [oven, fridge, washer];
  findProducts = () => [];
  handOver = () => ({ receipt: { receiptNo: 'DCM-1' }, transfer: { id: 77 } });
  axios.get.mockImplementation(async (url, config) => {
    if (url === '/api/warehouses') return { data: warehouses };
    if (url === '/api/stocks/warehouse/1') return { data: await stocks() };
    if (url === '/api/stocks/10/reservations') {
      return {
        data: {
          reserved: 1,
          unexplained: 0,
          lines: [{ source: 'ORDER', reference: 'ORD1', customerName: 'Ayşe Yılmaz', quantity: 1 }],
        },
      };
    }
    if (url === '/api/products') {
      return { data: { content: await findProducts(config.params), totalPages: 1 } };
    }
    return { data: [] };
  });
  axios.post.mockImplementation(async (url, body) => {
    if (url === SUGGESTIONS) return { data: await suggest(body) };
    if (url === HANDOVER) return { data: await handOver(body) };
    throw new Error(`beklenmeyen istek: ${url}`);
  });
});

const refuse = (status, errorCode, message, extra) => {
  const error = new Error(message);
  error.response = { status, data: { errorCode, message, ...extra } };
  throw error;
};
const calls = (url) => axios.post.mock.calls.filter(([called]) => called === url).map(([, body]) => body);
const save = () => fireEvent.click(screen.getByRole('button', { name: /Çıkışı Kaydet/ }));
const typePhone = (value) => fireEvent.change(screen.getByLabelText(/^Telefon/), { target: { value } });
const pick = async (name) => fireEvent.click(await screen.findByRole('radio', { name }));
const addToReceipt = (quantity = 1) => {
  fireEvent.change(screen.getByLabelText('Adet'), { target: { value: String(quantity) } });
  fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
};

const openForm = async (phone = AYSE_PHONE) => {
  render(<ServiceHandoverModal onClose={() => {}} />);
  fireEvent.change(await screen.findByLabelText(/Adı Soyadı/), { target: { value: 'Ayşe Yılmaz' } });
  fireEvent.change(screen.getByLabelText(/^Adres/), { target: { value: 'Niğde' } });
  typePhone(phone);
};

const openWithOven = async (phone) => {
  await openForm(phone);
  await pick('Fırın X');
  addToReceipt();
};

const expectFormKept = () => {
  expect(screen.getByLabelText(/Adı Soyadı/)).toHaveValue('Ayşe Yılmaz');
  expect(screen.getByLabelText(/^Adres/)).toHaveValue('Niğde');
  expect(screen.getByRole('button', { name: 'Kaldır' })).toBeInTheDocument();
};

describe('ServiceHandoverModal sipariş bağlantısı', () => {
  test('siparişe ayrılmış son ürün, sipariş seçilince makbuza eklenir ve bağlı gider', async () => {
    suggest = () => [suggestion(1, { phoneMatches: true })];
    await openForm();
    await pick('Buzdolabı Y');
    addToReceipt();
    expect(screen.getByText(/kullanılabilir 0, 1 eksik/)).toBeInTheDocument();

    await pick(/ORD1/);
    expect(screen.queryByText(/1 eksik/)).not.toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0]).toMatchObject({
      orderId: 1,
      orderLinkDeclined: false,
      items: [{ stockId: 10, productId: 5, quantity: 1 }],
    });
  });

  test('telefon eşleşiyorsa seçim yapılmadan kaydedilemez', async () => {
    suggest = () => [suggestion(1, { phoneMatches: true })];
    await openWithOven();
    await screen.findByRole('radio', { name: /ORD1/ });
    save();

    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expect(calls(HANDOVER)).toHaveLength(0);
    expectFormKept();
  });

  test('"Siparişe bağlama" geçerli bir seçimdir', async () => {
    suggest = () => [suggestion(1, { phoneMatches: true })];
    await openWithOven();
    await pick('Siparişe bağlama');
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0]).toMatchObject({ orderId: null, orderLinkDeclined: true });
  });

  test('telefon yalnızca istek gövdesinde ve tamamlanınca gider', async () => {
    await openWithOven('555 98');
    await waitFor(() => expect(calls(SUGGESTIONS)).toHaveLength(1));
    expect(calls(SUGGESTIONS)[0]).toEqual({ productIds: [6], customerPhone: null });
    typePhone(AYSE_PHONE);
    await waitFor(() => expect(calls(SUGGESTIONS)).toHaveLength(2));
    expect(calls(SUGGESTIONS)[1]).toEqual({ productIds: [6], customerPhone: '+905559876543' });
    [...axios.get.mock.calls, ...axios.post.mock.calls].forEach(([url]) =>
      expect(url).not.toMatch(/555|987/)
    );
  });

  test('kaydetmeden hemen önce değişen telefon için eski karar gönderilmez', async () => {
    suggest = (body) => [suggestion(2, { phoneMatches: body.customerPhone === '+905551112233' })];
    await openWithOven();
    await pick('Siparişe bağlama');
    typePhone(OTHER_PHONE);
    save();

    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('müşteri değişince önceki müşterinin siparişine bağlı kalmaz, yeniden sorulur', async () => {
    suggest = (body) => [suggestion(1, { phoneMatches: body.customerPhone === '+905559876543' })];
    await openWithOven();
    await pick(/ORD1/);
    typePhone(OTHER_PHONE);

    expect(await screen.findByText(/Seçtiğiniz sipariş artık/)).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /ORD1/ })).not.toBeChecked();
    save();
    await waitFor(() => expect(screen.getByRole('button', { name: /Çıkışı Kaydet/ })).toBeEnabled());
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('geç gelen eski yanıt yeni listenin yerine geçmez', async () => {
    let answerFirst;
    suggest = (body) =>
      body.customerPhone === '+905559876543'
        ? new Promise((resolve) => {
            answerFirst = () => resolve([suggestion(1, { phoneMatches: true })]);
          })
        : [suggestion(2)];
    await openWithOven();
    await waitFor(() => expect(answerFirst).toBeDefined());
    typePhone(OTHER_PHONE);
    await screen.findByRole('radio', { name: /ORD2/ });
    answerFirst();
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(screen.getByRole('radio', { name: /ORD2/ })).toBeInTheDocument();
    expect(screen.queryByRole('radio', { name: /ORD1/ })).not.toBeInTheDocument();
  });

  test('öneriler yüklenemezse form yine kaydeder', async () => {
    suggest = () => refuse(500, 'X', 'patladı');
    await openWithOven();
    expect(await screen.findByText(/Siparişler yüklenemedi/)).toBeInTheDocument();
    save();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0]).toMatchObject({ orderId: null, orderLinkDeclined: false });
  });

  test('sunucu karar isterse seçim çıkar; öneriler yüklenemese de devam edilebilir', async () => {
    suggest = () => refuse(500, 'X', 'patladı');
    handOver = (body) =>
      body.orderLinkDeclined
        ? { receipt: { receiptNo: 'DCM-2' }, transfer: { id: 78 } }
        : refuse(409, 'TRANSFER_011', 'Bu müşterinin açık siparişi var.');
    await openWithOven();
    await screen.findByText(/Siparişler yüklenemedi/);
    save();

    expect(await screen.findByText('Bu müşterinin açık siparişi var.')).toBeInTheDocument();
    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expectFormKept();
    await pick('Siparişe bağlama');
    save();
    expect(await screen.findByText('DCM-2')).toBeInTheDocument();
  });

  test('siparişin durumu değiştiyse öneriler yenilenir, seçim yeniden istenir', async () => {
    let closed = false;
    suggest = () => (closed ? [] : [suggestion(1)]);
    handOver = () => {
      closed = true;
      return refuse(400, 'VALIDATION_001', 'Siparişin durumu değişti; makbuz artık bu siparişe bağlanamaz.');
    };
    await openWithOven();
    await pick(/ORD1/);
    // Bağlanan siparişin ürünü makbuzda olmalı; yoksa istek hiç gitmez.
    await pick('Buzdolabı Y');
    addToReceipt();
    save();

    expect(await screen.findByText(/Siparişin durumu değişti/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('radio', { name: /ORD1/ })).not.toBeInTheDocument());
    expect(screen.getByLabelText(/Adı Soyadı/)).toHaveValue('Ayşe Yılmaz');
    save();
    await waitFor(() => expect(screen.getByRole('button', { name: /Çıkışı Kaydet/ })).toBeEnabled());
    expect(calls(HANDOVER)).toHaveLength(1);
  });

  test('ürünü makbuzda olmayan siparişe bağlanmaz', async () => {
    suggest = () => [suggestion(1)];
    await openWithOven();
    await pick('Buzdolabı Y');
    await pick(/ORD1/);
    save();

    expect(await screen.findByText(/siparişin ürünü makbuzda yok/)).toBeInTheDocument();
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('yetersiz stok uyarısından rezerveyi kimin tuttuğu açılır, form yerinde kalır', async () => {
    await openForm();
    await pick('Buzdolabı Y');
    addToReceipt();
    fireEvent.click(screen.getByRole('button', { name: /Rezerveyi kim tutuyor/ }));

    expect(await screen.findByRole('row', { name: /Sipariş ORD1 Ayşe Yılmaz 1/ })).toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole('dialog', { name: /Rezerve/ }), { key: 'Escape' });
    expect(screen.queryByRole('row', { name: /ORD1/ })).not.toBeInTheDocument();
    expectFormKept();
  });
});

/**
 * Stok yetmeyince makbuz kesilemiyor, elle fiş yazılıyordu. Form eksiği sormalı, onayı sunucunun
 * bildirdiği sayıyla göndermeli ve hiçbir yanıtta yazılanları kaybetmemeli.
 */
describe('ServiceHandoverModal eksik stok', () => {
  const EMANET = { id: 1, name: 'Emanet', warehouseType: 'EMANET_DEPO' };
  const shortage = (extra) => ({
    stockId: 12,
    productId: 7,
    productName: 'Çamaşır Makinesi X',
    warehouseName: 'Merkez',
    available: -3,
    requested: 1,
    shortage: 1,
    onShelf: 0,
    blockedByConsignment: false,
    ...extra,
  });
  const fridgeShortage = shortage({
    stockId: 10,
    productId: 5,
    productName: 'Buzdolabı Y',
    available: 0,
    onShelf: 1,
  });
  const ask = (...shortages) =>
    refuse(409, 'STOCK_006', 'Stok yetmiyor. Yine de çıkış yapılsın mı?', { shortages });
  const RECEIPT = { receipt: { receiptNo: 'DCM-1' }, transfer: { id: 77 } };

  const dialog = () => screen.findByRole('dialog', { name: /Stok yetmiyor/ });
  const queryDialog = () => screen.queryByRole('dialog', { name: /Stok yetmiyor/ });
  const confirm = () => fireEvent.click(screen.getByRole('button', { name: 'Eksiğe düşerek kaydet' }));
  const saveButton = () => screen.getByRole('button', { name: /Çıkışı Kaydet/ });
  const openWith = async (name, quantity) => {
    await openForm();
    await pick(name);
    addToReceipt(quantity);
  };

  test('eksideki satır gerçek sayısıyla görünür ve seçilebilir', async () => {
    await openForm();
    const washerRow = await screen.findByRole('row', { name: /Çamaşır Makinesi X/ });
    expect(washerRow).toHaveTextContent('-3');
    await pick('Çamaşır Makinesi X');
    addToReceipt(2);

    expect(screen.getByText(/kullanılabilir -3, 2 eksik/)).toBeInTheDocument();
    expect(washerRow).toHaveTextContent('-5');
    expect(screen.getByLabelText('Adet')).toBeValid();
  });

  test('emanet depoda biten ürün seçilemez', async () => {
    warehouses = [EMANET];
    stocks = () => [
      { ...oven, warehouse: EMANET },
      { ...washer, quantity: 0, warehouse: EMANET },
    ];
    await openForm();
    expect(await screen.findByRole('radio', { name: 'Çamaşır Makinesi X' })).toBeDisabled();
    await pick('Fırın X');
    addToReceipt(5);

    expect(screen.getByText(/en fazla adet: 4/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Kaldır' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /kaydı olmayan ürünlerde ara/ })).not.toBeInTheDocument();
  });

  test('onay, sunucunun bildirdiği eksikleri geri gönderir', async () => {
    handOver = (body) => (body.acknowledgedShortages.length ? RECEIPT : ask(shortage({ shortage: 2 })));
    await openWith('Çamaşır Makinesi X', 1);
    save();
    await dialog();
    expect(calls(HANDOVER)[0].acknowledgedShortages).toEqual([]);
    confirm();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[1].acknowledgedShortages).toEqual([{ productId: 7, quantity: 2 }]);
  });

  test('ikinci 409 pencereyi yeni sayılarla yeniler', async () => {
    handOver = (body) => {
      const approved = body.acknowledgedShortages[0]?.quantity || 0;
      if (approved >= 4) return RECEIPT;
      return ask(shortage({ available: 0, requested: 4, shortage: approved ? 4 : 3 }));
    };
    await openWith('Çamaşır Makinesi X', 4);
    save();
    expect(await dialog()).toHaveTextContent('3 eksik');
    confirm();

    expect(await screen.findByText(/Stok bu arada değişti/)).toBeInTheDocument();
    expect(await dialog()).toHaveTextContent('4 eksik');
    await waitFor(() => expect(screen.getByRole('button', { name: 'Eksiğe düşerek kaydet' })).toBeEnabled());
    confirm();
    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[2].acknowledgedShortages).toEqual([{ productId: 7, quantity: 4 }]);
  });

  test('"Geri dön" formu olduğu gibi bırakır, onay sonraki kayda taşınmaz', async () => {
    handOver = () => ask(shortage());
    await openWith('Çamaşır Makinesi X', 1);
    save();
    await dialog();
    fireEvent.click(screen.getByRole('button', { name: 'Geri dön' }));

    expect(queryDialog()).not.toBeInTheDocument();
    expectFormKept();
    expect(saveButton()).toHaveFocus();
    save();
    await dialog();
    expect(calls(HANDOVER)[1].acknowledgedShortages).toEqual([]);
  });

  test('onaylı kayıt başka nedenle reddedilirse neden formda görünür', async () => {
    handOver = (body) =>
      body.acknowledgedShortages.length ? refuse(500, 'X', 'Sunucu yanıt vermedi.') : ask(shortage());
    await openWith('Çamaşır Makinesi X', 1);
    save();
    await dialog();
    confirm();

    expect(await screen.findByText('Sunucu yanıt vermedi.')).toBeInTheDocument();
    expect(queryDialog()).not.toBeInTheDocument();
    expectFormKept();
  });

  test('"Bu siparişe bağla" siparişi formda seçer; eksik kalmadıysa bir daha sorulmaz', async () => {
    // Sipariş form açıldıktan sonra gelmiş olabilir; pencere güncel öneriyi göstermeli.
    let ordered = false;
    suggest = () => (ordered ? [suggestion(1)] : []);
    handOver = (body) => {
      ordered = true;
      return body.orderId === 1 ? RECEIPT : ask(fridgeShortage);
    };
    await openWith('Buzdolabı Y', 1);
    save();
    expect(await dialog()).toHaveTextContent('Rafta 1 adet var: ORD1, Ayşe Yılmaz için 1 adet ayrılmış.');
    fireEvent.click(screen.getByRole('button', { name: /Bu siparişe bağla/ }));

    expect(queryDialog()).not.toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /ORD1/ })).toBeChecked();
    expect(calls(HANDOVER)).toHaveLength(1);
    expectFormKept();
    save();
    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[1]).toMatchObject({ orderId: 1, acknowledgedShortages: [] });
  });

  test('öneriler hiç yüklenemese de "Siparişe bağlama" kararı onaya kadar korunur', async () => {
    suggest = () => refuse(500, 'X', 'patladı');
    handOver = (body) => (body.acknowledgedShortages.length ? RECEIPT : ask(shortage()));
    await openWith('Çamaşır Makinesi X', 1);
    await pick('Siparişe bağlama');
    save();
    await dialog();
    confirm();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[1]).toMatchObject({
      orderId: null,
      orderLinkDeclined: true,
      acknowledgedShortages: [{ productId: 7, quantity: 1 }],
    });
  });

  test('eksik sorulurken öneriler yenilenemezse seçilen sipariş korunur', async () => {
    let broken = false;
    suggest = () => (broken ? refuse(500, 'X', 'patladı') : [suggestion(1, { phoneMatches: true })]);
    handOver = (body) => {
      broken = true;
      return body.acknowledgedShortages.length ? RECEIPT : ask(fridgeShortage);
    };
    await openWith('Buzdolabı Y', 2);
    await pick(/ORD1/);
    save();
    await dialog();
    confirm();

    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[1]).toMatchObject({ orderId: 1, orderLinkDeclined: false });
  });

  test('telefon değiştikten sonra öneriler yüklenemezse önceki müşteri için verilen karar gönderilmez', async () => {
    suggest = (body) =>
      body.customerPhone === '+905559876543' ? [suggestion(1)] : refuse(500, 'X', 'patladı');
    await openWith('Buzdolabı Y', 1);
    await pick('Siparişe bağlama');
    typePhone(OTHER_PHONE);
    save();

    expect(await screen.findAllByText(/Siparişi seçin ya da/)).not.toHaveLength(0);
    expect(screen.queryByRole('radio', { name: /ORD1/ })).not.toBeInTheDocument();
    expect(calls(HANDOVER)).toHaveLength(0);
  });

  test('bağlı sipariş düşünce kalem sınırı aştığını gösterir', async () => {
    suggest = (body) => [suggestion(1, { phoneMatches: body.customerPhone === '+905559876543' })];
    await openWith('Buzdolabı Y', 1);
    await pick(/ORD1/);
    expect(screen.queryByText(/1 eksik/)).not.toBeInTheDocument();
    typePhone(OTHER_PHONE);

    expect(await screen.findByText(/Seçtiğiniz sipariş artık/)).toBeInTheDocument();
    expect(screen.getByText(/kullanılabilir 0, 1 eksik/)).toBeInTheDocument();
  });

  test('emanet depoda sipariş düşünce kalem en fazla kaç adet çıkabileceğini yazar', async () => {
    warehouses = [EMANET];
    stocks = () => [{ ...fridge, warehouse: EMANET }];
    const lines = [{ productId: 5, productName: 'Buzdolabı Y', remaining: 1, warehouseName: 'Emanet' }];
    suggest = (body) => [suggestion(1, { phoneMatches: body.customerPhone === '+905559876543', lines })];
    await openForm();
    await pick('Buzdolabı Y');
    await pick(/ORD1/);
    addToReceipt();
    typePhone(OTHER_PHONE);

    expect(await screen.findByText(/Emanet depodan en fazla 0 adet çıkabilir/)).toBeInTheDocument();
  });

  test('stok yenilenemezse ürün listesi ve kalem uyarısı kaybolmaz', async () => {
    let loads = 0;
    stocks = () => (++loads === 1 ? [oven, washer] : refuse(500, 'X', 'patladı'));
    handOver = () => ask(shortage());
    await openWith('Çamaşır Makinesi X', 1);
    save();
    await dialog();
    fireEvent.click(screen.getByRole('button', { name: 'Geri dön' }));

    expect(loads).toBe(2);
    expect(screen.getByRole('radio', { name: 'Fırın X' })).toBeInTheDocument();
    expect(screen.getByText(/kullanılabilir -3, 1 eksik/)).toBeInTheDocument();
  });

  test('kaydederken form değiştirilemez ve kapatılamaz', async () => {
    handOver = () => new Promise(() => {});
    const onClose = jest.fn();
    render(<ServiceHandoverModal onClose={onClose} />);
    fireEvent.change(await screen.findByLabelText(/Adı Soyadı/), { target: { value: 'Ayşe Yılmaz' } });
    fireEvent.change(screen.getByLabelText(/^Adres/), { target: { value: 'Niğde' } });
    typePhone(AYSE_PHONE);
    await pick('Fırın X');
    addToReceipt();
    save();
    await waitFor(() => expect(calls(HANDOVER)).toHaveLength(1));

    screen.getAllByRole('button', { name: /Kapat|Vazgeç/ }).forEach((button) => fireEvent.click(button));
    expect(onClose).not.toHaveBeenCalled();
    ['textbox', 'spinbutton', 'combobox', 'radio'].forEach((role) =>
      screen.getAllByRole(role).forEach((field) => expect(field).toBeDisabled())
    );
    expect(screen.getByRole('button', { name: 'Kaldır' })).toBeDisabled();
    fireEvent.click(screen.getByRole('row', { name: /Çamaşır Makinesi X/ }));
    expect(screen.getByRole('radio', { name: 'Çamaşır Makinesi X' })).not.toBeChecked();
  });

  test('form kapandıktan sonra kayıt gönderilmez', async () => {
    let answer;
    suggest = () => new Promise((resolve) => (answer = () => resolve([])));
    const { unmount } = render(<ServiceHandoverModal onClose={() => {}} />);
    fireEvent.change(await screen.findByLabelText(/Adı Soyadı/), { target: { value: 'Ayşe Yılmaz' } });
    fireEvent.change(screen.getByLabelText(/^Adres/), { target: { value: 'Niğde' } });
    typePhone(AYSE_PHONE);
    await pick('Fırın X');
    addToReceipt();
    save();
    await waitFor(() => expect(answer).toBeDefined());
    unmount();
    answer();
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(calls(HANDOVER)).toHaveLength(0);
  });
});

describe('ServiceHandoverModal depoda kaydı olmayan ürün', () => {
  const HANGING = { id: 9, name: 'Askılı Dolap', sku: 'AD' };
  const search = async (text) => {
    await openForm();
    fireEvent.change(await screen.findByPlaceholderText(/Ürün adı, stok kodu/), { target: { value: text } });
    fireEvent.click(screen.getByRole('button', { name: /kaydı olmayan ürünlerde ara/ }));
  };

  test('bulunup eklenir ve satır numarası olmadan gider', async () => {
    findProducts = () => [HANGING, fridge.product];
    await search('dola');
    await pick('Askılı Dolap');
    // Depoda kaydı olan ürün burada ikinci kez çıkmaz; setlerin kendi stoğu yoktur.
    expect(screen.getAllByRole('radio', { name: 'Buzdolabı Y' })).toHaveLength(1);
    const [, config] = axios.get.mock.calls.find(([url]) => url === '/api/products');
    expect(config.params).toMatchObject({ search: 'dola', productType: 'SIMPLE' });

    addToReceipt(2);
    expect(screen.getByText(/kullanılabilir 0, 2 eksik/)).toBeInTheDocument();
    save();
    expect(await screen.findByText('DCM-1')).toBeInTheDocument();
    expect(calls(HANDOVER)[0].items).toEqual([{ stockId: null, productId: 9, quantity: 2 }]);
  });

  test('hiç stoğu olmayan depoda da aranabilir', async () => {
    stocks = () => [];
    findProducts = () => [HANGING];
    await search('dolap');
    expect(await screen.findByRole('radio', { name: 'Askılı Dolap' })).toBeEnabled();
  });

  test('depo stokları okunamadıysa kaydı olmayan ürün aranmaz', async () => {
    stocks = () => refuse(500, 'X', 'patladı');
    await openForm();
    expect(await screen.findByText('Bu depoda stok bulunmuyor.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /kaydı olmayan ürünlerde ara/ })).not.toBeInTheDocument();
  });

  test('arama hatası boş sonuçtan ayrı görünür ve yeniden denenir', async () => {
    let broken = true;
    findProducts = () => (broken ? refuse(500, 'X', 'Arama çalışmadı.') : []);
    await search('dolap');
    expect(await screen.findByText(/Arama çalışmadı/)).toBeInTheDocument();
    broken = false;
    fireEvent.click(screen.getByRole('button', { name: /Yeniden dene/ }));
    expect(await screen.findByText(/Bu adla başka ürün bulunamadı/)).toBeInTheDocument();
  });

  test('depo değişince önceki depo için seçilen ürün eklenemez', async () => {
    warehouses = [MERKEZ, { id: 2, name: 'Emanet', warehouseType: 'EMANET_DEPO' }];
    findProducts = () => [HANGING];
    await openForm();
    const depot = screen.getByLabelText(/Çıkış Deposu/);
    fireEvent.change(depot, { target: { value: '1' } });
    await screen.findByRole('radio', { name: 'Fırın X' });
    fireEvent.change(screen.getByPlaceholderText(/Ürün adı, stok kodu/), { target: { value: 'dolap' } });
    fireEvent.click(screen.getByRole('button', { name: /kaydı olmayan ürünlerde ara/ }));
    await pick('Askılı Dolap');
    fireEvent.change(depot, { target: { value: '2' } });

    expect(await screen.findByText('Listeden seçin')).toBeInTheDocument();
    expect(screen.getByLabelText('Adet')).toBeDisabled();
  });
});
