import React from 'react';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import HandoverContentsEditModal from '../HandoverContentsEditModal';

jest.mock('axios', () => ({ get: jest.fn(), put: jest.fn(), post: jest.fn() }));

/**
 * Düzeltme ekranı, rafta kalmayan malı makbuza yazdırmıyordu; oysa mal çoktan çıkmış oluyordu.
 * Yeni makbuzla aynı soru sorulur, emanet depoda bugünkü sınır sürer.
 */

const MERKEZ = { id: 1, name: 'Merkez', warehouseType: 'STANDART' };
const SUBE = { id: 2, name: 'Şube', warehouseType: 'STANDART' };
const EMANET = { id: 3, name: 'Emanet', warehouseType: 'EMANET_DEPO' };
const fridge = { id: 5, name: 'Buzdolabı Y', sku: 'BZ' };
const receipt = { id: 70, kind: 'SERVICE_HANDOVER', receiptNo: 'DCM-7', revision: 1 };

let stocks;
let transfer;
let onSaved;
let onClose;
let corrections;
let orderShare;

const row = (id, warehouse, quantity) => ({
  id,
  quantity,
  reservedQuantity: 0,
  consignedQuantity: 0,
  product: fridge,
  warehouse,
});

beforeEach(() => {
  jest.clearAllMocks();
  window.HTMLElement.prototype.scrollIntoView = jest.fn();
  onSaved = jest.fn();
  onClose = jest.fn();
  // Makbuzdaki 2 adet zaten düşmüş; rafta 0 var.
  stocks = { 1: [row(10, MERKEZ, 0)], 2: [], 3: [row(30, EMANET, 0)] };
  transfer = {
    id: 77,
    status: 'COMPLETED',
    sourceWarehouse: MERKEZ,
    customerFullName: 'Ayşe Yılmaz',
    updatedAt: '2026-12-29T10:00:00',
    items: [{ id: 1, stockId: 10, product: fridge, quantity: 2 }],
  };
  corrections = [];
  orderShare = [];
  axios.post.mockImplementation(async (url) => {
    if (url === '/api/stock-transfers/order-suggestions') return { data: orderShare };
    if (url === '/api/stock-transfers/slip-corrections') return { data: corrections };
    throw new Error(`beklenmeyen istek: ${url}`);
  });
  axios.get.mockImplementation(async (url) => {
    if (url === '/api/warehouses') return { data: [MERKEZ, SUBE, EMANET] };
    if (url === '/api/admin/stock-transfers/77') return { data: transfer };
    if (url === '/api/products') {
      return { data: { content: [{ id: 9, name: 'Askılı Dolap', sku: 'AD' }], totalPages: 1 } };
    }
    const depot = url.match(/^\/api\/stocks\/warehouse\/(\d+)$/);
    if (depot) return { data: stocks[depot[1]] };
    throw new Error(`beklenmeyen istek: ${url}`);
  });
});

const answer = (status, data) => Object.assign(new Error('ret'), { response: { status, data } });
const shortage = (count) => ({
  stockId: 10,
  productId: 5,
  productName: 'Buzdolabı Y',
  warehouseName: 'Merkez',
  available: 0,
  requested: count,
  shortage: count,
  onShelf: 0,
  blockedByConsignment: false,
});
const ask = (count) => answer(409, { errorCode: 'STOCK_006', shortages: [shortage(count)] });

const openForm = async () => {
  render(
    <HandoverContentsEditModal transfer={{ id: 77 }} receipt={receipt} onClose={onClose} onSaved={onSaved} />
  );
  await screen.findByLabelText('Buzdolabı Y adedi');
  await screen.findByRole('radio', { name: 'Buzdolabı Y' });
  fireEvent.change(screen.getByLabelText(/Düzenleme Sebebi/), { target: { value: 'Eksik yazılmış' } });
};
const setQuantity = (value) =>
  fireEvent.change(screen.getByLabelText('Buzdolabı Y adedi'), { target: { value: String(value) } });
const review = () => fireEvent.click(screen.getByRole('button', { name: /Gözden Geçir/ }));
const save = () => fireEvent.click(screen.getByRole('button', { name: /Onayla ve Stoğu Düzelt/ }));
const confirm = () => fireEvent.click(screen.getByRole('button', { name: 'Eksiğe düşerek kaydet' }));
const dialog = () => screen.findByRole('dialog', { name: /Stok yetmiyor/ });
const sent = () => axios.put.mock.calls.map(([, body]) => body);

describe('HandoverContentsEditModal eksik stok', () => {
  test('artırılan adet uyarılır, sorulur ve onayla kaydedilir', async () => {
    axios.put.mockRejectedValueOnce(ask(1)).mockResolvedValueOnce({ data: { ok: true } });
    await openForm();
    expect(screen.queryByText(/eksik/)).not.toBeInTheDocument();
    setQuantity(3);
    expect(screen.getByText(/Stok yetmiyor: 1 eksik/)).toBeInTheDocument();
    expect(screen.getByLabelText('Buzdolabı Y adedi')).toBeValid();
    review();
    save();
    await dialog();
    confirm();

    await waitFor(() => expect(onSaved).toHaveBeenCalledWith({ ok: true }));
    expect(sent()[0].acknowledgedShortages).toEqual([]);
    expect(sent()[1]).toMatchObject({
      acknowledgedShortages: [{ productId: 5, quantity: 1 }],
      items: [{ stockId: 10, productId: 5, quantity: 3 }],
    });
  });

  test('"Geri dön" ve Esc yalnızca soruyu kapatır, yazılanlar durur', async () => {
    axios.put.mockRejectedValue(ask(1));
    await openForm();
    setQuantity(3);
    review();
    save();
    fireEvent.keyDown(await dialog(), { key: 'Escape' });

    expect(screen.queryByRole('dialog', { name: /Stok yetmiyor/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Onayla ve Stoğu Düzelt/ })).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: /Düzenlemeye Dön/ }));
    expect(await screen.findByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
    expect(screen.getByLabelText(/Düzenleme Sebebi/)).toHaveValue('Eksik yazılmış');
    expect(onClose).not.toHaveBeenCalled();
  });

  test('onaylı kayıt başka nedenle reddedilirse soru kapanır, neden formda görünür', async () => {
    axios.put
      .mockRejectedValueOnce(ask(1))
      .mockRejectedValueOnce(answer(409, { message: 'Kayıt başkası tarafından değiştirildi.' }));
    await openForm();
    setQuantity(3);
    review();
    save();
    await dialog();
    confirm();

    expect(await screen.findByText('Kayıt başkası tarafından değiştirildi.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: /Stok yetmiyor/ })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
  });

  test('yeni depoda kaydı olmayan ürün satır numarası olmadan gönderilir', async () => {
    axios.put.mockResolvedValue({ data: {} });
    await openForm();
    fireEvent.change(screen.getByLabelText('Depo'), { target: { value: '2' } });
    expect(await screen.findByText(/Stok yetmiyor: 2 eksik/)).toBeInTheDocument();
    review();
    save();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0]).toMatchObject({
      sourceWarehouseId: 2,
      items: [{ stockId: null, productId: 5, quantity: 2 }],
    });
  });

  test('depoda kaydı olmayan ürün makbuza yeni kalem olarak eklenir', async () => {
    axios.put.mockResolvedValue({ data: {} });
    await openForm();
    fireEvent.change(screen.getByPlaceholderText(/Ürün adı, stok kodu/), { target: { value: 'dolap' } });
    fireEvent.click(screen.getByRole('button', { name: /kaydı olmayan ürünlerde ara/ }));
    fireEvent.click(await screen.findByRole('radio', { name: 'Askılı Dolap' }));
    fireEvent.change(screen.getByLabelText('Adet'), { target: { value: '1' } });
    fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
    expect(screen.getByLabelText('Askılı Dolap adedi')).toHaveValue(1);
    review();
    save();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0].items).toEqual([
      { stockId: 10, productId: 5, quantity: 2 },
      { stockId: null, productId: 9, quantity: 1 },
    ]);
  });

  test('emanet depoda sınır aşılamaz', async () => {
    transfer.sourceWarehouse = EMANET;
    transfer.items[0].stockId = 30;
    await openForm();
    setQuantity(3);
    expect(screen.getByText('En fazla 2 adet çıkılabilir.')).toBeInTheDocument();
    review();
    expect(screen.queryByRole('button', { name: /Onayla ve Stoğu Düzelt/ })).not.toBeInTheDocument();
  });
});

/**
 * Sınır siparişin açık payını saymıyordu: sunucunun kabul ettiği düzeltme emanet depoda
 * engelleniyor, öbür depolarda "Stok yetmiyor" uyarısı boş yere çıkıyordu.
 */
describe('HandoverContentsEditModal bağlı siparişin payı', () => {
  /** @param deductedByOrder kalan adedin, siparişin kendi tesliminde stoktan düşmüş kısmı */
  const linkTo = (warehouse, stockId, status, remaining, deductedByOrder = 0) => {
    transfer = {
      ...transfer,
      orderId: 9,
      orderNumber: 'ORD9',
      sourceWarehouse: warehouse,
      items: [{ id: 1, stockId, product: fridge, quantity: 2 }],
    };
    const line = { productId: 5, remaining, warehouseName: warehouse.name, deductedByOrder };
    orderShare = [{ orderId: 9, status, lines: [line] }];
  };
  const reserved = (id, warehouse, units) => ({ ...row(id, warehouse, units), reservedQuantity: units });

  test('emanet depoda siparişe ayrılmış mal kadar artırılabilir, fazlası engellenir', async () => {
    linkTo(EMANET, 30, 'PREPARING', 1);
    stocks[3] = [reserved(30, EMANET, 1)];
    axios.put.mockResolvedValue({ data: {} });
    await openForm();
    setQuantity(4);
    expect(screen.getByText('En fazla 3 adet çıkılabilir.')).toBeInTheDocument();
    setQuantity(3);
    review();
    save();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0].items).toEqual([{ stockId: 30, productId: 5, quantity: 3 }]);
  });

  test('siparişe ayrılmış mal için "Stok yetmiyor" uyarısı çıkmaz', async () => {
    linkTo(MERKEZ, 10, 'PREPARING', 1);
    stocks[1] = [reserved(10, MERKEZ, 1)];
    await openForm();
    setQuantity(3);
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
    setQuantity(4);
    expect(screen.getByText(/Stok yetmiyor: 1 eksik/)).toBeInTheDocument();
  });

  test('siparişin tesliminde stoktan düşmüş mal yeniden stoktan istenmez', async () => {
    linkTo(MERKEZ, 10, 'DELIVERED', 1, 1);
    await openForm();
    setQuantity(3);
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
    expect(axios.post).toHaveBeenCalledWith('/api/stock-transfers/order-suggestions', {
      orderId: 9,
      includeDelivered: true,
    });
  });

  test('teslim edilmiş siparişin geri gelip yeniden ayrılan malı stoktan düşer ama eksik sayılmaz', async () => {
    linkTo(EMANET, 30, 'DELIVERED', 1);
    stocks[3] = [reserved(30, EMANET, 1)];
    await openForm();
    setQuantity(4);
    expect(screen.getByText('En fazla 3 adet çıkılabilir.')).toBeInTheDocument();
    setQuantity(3);
    review();
    const effect = await screen.findByRole('row', { name: /Buzdolabı Y/ });
    expect(effect).toHaveTextContent('−1 stoktan düşer');
    expect(effect).not.toHaveTextContent('yalnızca makbuza yazılır');
  });

  test('teslimde düşmüş ve yeniden ayrılmış adet birer kez sayılır, başkasının malı sayılmaz', async () => {
    linkTo(EMANET, 30, 'DELIVERED', 2, 1);
    // Ayrılmış iki adedin biri başka siparişin.
    stocks[3] = [reserved(30, EMANET, 2)];
    await openForm();
    setQuantity(5);
    expect(screen.getByText('En fazla 4 adet çıkılabilir.')).toBeInTheDocument();
    setQuantity(4);
    expect(screen.queryByText(/En fazla/)).not.toBeInTheDocument();
  });

  test('fişte siparişe ayrılmış mal için stok seçimi sorulur, eksik uyarısı çıkmaz', async () => {
    linkTo(MERKEZ, 10, 'PREPARING', 1);
    Object.assign(transfer, { paperSlipNo: 'A-12', transferDate: '2026-12-20T14:30:00' });
    stocks[1] = [reserved(10, MERKEZ, 1)];
    corrections = [{ productId: 5, at: '2026-12-22T09:15:00', by: 'ayşe', oldQuantity: 5, newQuantity: 1 }];
    await openForm();
    setQuantity(3);
    fireEvent.click(await screen.findByRole('radio', { name: 'Stoktan düş' }));
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
  });

  test('siparişin payı okunamazsa sınır uydurulmaz, yeniden denenir', async () => {
    linkTo(MERKEZ, 10, 'PREPARING', 1);
    stocks[1] = [reserved(10, MERKEZ, 1)];
    axios.post.mockRejectedValueOnce(answer(500, { message: 'Sipariş okunamadı.' }));
    render(
      <HandoverContentsEditModal
        transfer={{ id: 77 }}
        receipt={receipt}
        onClose={onClose}
        onSaved={onSaved}
      />
    );
    expect(await screen.findByText('Sipariş okunamadı.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Tekrar Dene' }));
    expect(await screen.findByLabelText('Buzdolabı Y adedi')).toBeInTheDocument();
  });
});

describe('HandoverContentsEditModal elle fiş', () => {
  const slipNo = () => screen.getByLabelText(/^Fiş No/);
  const setSlip = (value) => fireEvent.change(slipNo(), { target: { value } });
  const saveSlip = () => fireEvent.click(screen.getByRole('button', { name: /Onayla ve Kaydet/ }));
  const effect = () => screen.findByRole('row', { name: /Buzdolabı Y/ });
  const correction = { productId: 5, at: '2026-12-22T09:15:00', by: 'ayşe', oldQuantity: 5, newQuantity: 3 };
  const recordOnly = () => screen.findByRole('radio', { name: /yalnızca makbuza yaz/ });

  beforeEach(() => {
    transfer.paperSlipNo = 'A-12';
    transfer.transferDate = '2026-12-20T14:30:00.123';
    axios.put.mockResolvedValue({ data: {} });
  });

  test('yalnızca fiş no değişince kalemler makbuzdaki hâliyle gider ve stok değişmez', async () => {
    transfer.items[0].stockId = null;
    await openForm();
    setSlip(' B-12 ');
    review();
    expect(screen.getByText(/stok değişmez/)).toBeInTheDocument();
    expect(screen.getByText('A-12')).toBeInTheDocument();
    saveSlip();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0]).toMatchObject({
      paperSlipNo: 'B-12',
      sourceWarehouseId: 1,
      items: [{ stockId: null, productId: 5, quantity: 2 }],
    });
  });

  test('iadesi olan makbuzda yalnızca fiş no düzeltilir', async () => {
    transfer.returnedQuantity = 1;
    stocks[1] = [];
    render(
      <HandoverContentsEditModal
        transfer={{ id: 77 }}
        receipt={receipt}
        onClose={onClose}
        onSaved={onSaved}
      />
    );
    expect(await screen.findByText(/iade kaydı var/)).toBeInTheDocument();
    expect(screen.getByLabelText('Buzdolabı Y adedi')).toBeDisabled();
    expect(screen.getByLabelText('Depo')).toBeDisabled();
    expect(screen.getByRole('button', { name: /kalemini kaldır/ })).toBeDisabled();
    expect(screen.queryByPlaceholderText(/Ürün adı, stok kodu/)).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText(/Düzenleme Sebebi/), { target: { value: 'Yanlış yazılmış' } });
    setSlip('B-12');
    review();
    saveSlip();

    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0].items).toEqual([{ stockId: 10, productId: 5, quantity: 2 }]);
  });

  test('fiş no silinemez, ileri tarihli çıkışta hiç sorulmaz', async () => {
    await openForm();
    setSlip('  ');
    review();
    expect(screen.getByText('Fiş numarasını yazın.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Onayla/ })).not.toBeInTheDocument();
  });

  test('ileri tarihli çıkışta fiş no alanı yoktur', async () => {
    transfer.paperSlipNo = null;
    transfer.scheduledDeliveryAt = '2026-12-30T10:00:00';
    await openForm();
    expect(screen.queryByLabelText(/^Fiş No/)).not.toBeInTheDocument();
  });

  test('daha önce girilmiş fiş, fiş no alanında söylenir', async () => {
    const message = '"B-12" numaralı fiş bu depo için zaten girilmiş: DCM-3.';
    axios.put.mockRejectedValueOnce(answer(409, { errorCode: 'TRANSFER_012', message }));
    await openForm();
    setSlip('B-12');
    review();
    saveSlip();

    await waitFor(() => expect(slipNo()).toHaveAccessibleDescription(expect.stringContaining('DCM-3')));
    expect(screen.getByLabelText(/Düzenleme Sebebi/)).toHaveValue('Eksik yazılmış');
  });

  test('eklenen adet için stok düzeltmesi sorulur, eski adet sorulmaz', async () => {
    corrections = [correction];
    await openForm();
    expect(screen.queryByText(/stok elle değişmiş/)).not.toBeInTheDocument();
    setQuantity(3);
    expect(await screen.findByText('Eklenen 1 adet için seçin.')).toBeInTheDocument();
    expect(axios.post.mock.calls[0][1]).toEqual({
      warehouseId: 1,
      handedOverAt: '2026-12-20T14:30:00',
      productIds: [5],
    });
    review();
    expect(await screen.findByText(/Stoğu elle değişmiş ürünlerde/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Onayla/ })).not.toBeInTheDocument();

    fireEvent.click(await recordOnly());
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
    review();
    expect(await effect()).toHaveTextContent('1 adet yalnızca makbuza yazılır, stok değişmez');
    save();
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    expect(sent()[0]).toMatchObject({
      paperSlipNo: null,
      items: [{ stockId: 10, productId: 5, quantity: 3, stockDecision: 'RECORD_ONLY' }],
    });
  });

  test('sunucu stok seçimi isterse forma dönülür ve soru çıkar', async () => {
    axios.put.mockImplementationOnce(async () => {
      corrections = [correction];
      throw answer(409, { errorCode: 'TRANSFER_013', message: 'Fiş tarihinden sonra düzeltilmiş.' });
    });
    await openForm();
    setQuantity(3);
    await waitFor(() => expect(axios.post).toHaveBeenCalled());
    review();
    fireEvent.click(await screen.findByRole('button', { name: /Onayla ve Stoğu Düzelt/ }));

    expect(await screen.findByText('Fiş tarihinden sonra düzeltilmiş.')).toBeInTheDocument();
    expect(await recordOnly()).not.toBeChecked();
    expect(screen.getByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
  });

  test('stoktan hiç düşmemiş kalem artırılınca da düşmez, sorulmaz ve eksik sayılmaz', async () => {
    corrections = [correction];
    transfer.items[0].untouchedQuantity = 2;
    await openForm();
    setQuantity(3);
    expect(screen.queryByText(/Stok yetmiyor/)).not.toBeInTheDocument();
    review();
    expect(await effect()).toHaveTextContent('1 adet yalnızca makbuza yazılır, stok değişmez');
    expect(within(await effect()).queryByText(/stoktan düşer/)).not.toBeInTheDocument();
    expect(axios.post).not.toHaveBeenCalled();
  });

  test('siparişin tesliminde düşmüş adet azaltılınca stoğa dönmez', async () => {
    Object.assign(transfer.items[0], { orderQuantity: 2, deductedByOrder: 2 });
    await openForm();
    setQuantity(1);
    review();
    expect(await effect()).toHaveTextContent('1 adet bu makbuzla stoktan düşmemişti, stok değişmez');
    expect(screen.queryByText(/stoğa geri döner/)).not.toBeInTheDocument();
  });

  describe('emanet depoda', () => {
    const washer = { id: 8, name: 'Çamaşır Makinesi X', sku: 'CM' };
    const addWasher = (quantity) => {
      fireEvent.click(screen.getByRole('radio', { name: 'Çamaşır Makinesi X' }));
      fireEvent.change(screen.getByLabelText('Adet'), { target: { value: String(quantity) } });
      fireEvent.click(screen.getByRole('button', { name: 'Ekle' }));
    };

    beforeEach(() => {
      transfer.sourceWarehouse = EMANET;
      transfer.items[0].stockId = 30;
      stocks[3].push({ ...row(31, EMANET, 0), product: washer });
    });

    test('malı elle düşülmüş ürün eklenir ve yalnızca makbuza yazılır', async () => {
      corrections = [{ ...correction, productId: 8, oldQuantity: 2, newQuantity: 0 }];
      await openForm();
      addWasher(2);
      expect(screen.getByText('En fazla 0 adet çıkılabilir.')).toBeInTheDocument();
      fireEvent.click(await recordOnly());
      expect(screen.queryByText(/En fazla/)).not.toBeInTheDocument();
      review();
      fireEvent.click(await screen.findByRole('button', { name: /Onayla ve Stoğu Düzelt/ }));

      await waitFor(() => expect(onSaved).toHaveBeenCalled());
      expect(sent()[0].items).toEqual([
        { stockId: 30, productId: 5, quantity: 2 },
        { stockId: 31, productId: 8, quantity: 2, stockDecision: 'RECORD_ONLY' },
      ]);
    });

    test('eklenen kalem stoktan düşecekse sınır sürer', async () => {
      corrections = [{ ...correction, productId: 8, oldQuantity: 2, newQuantity: 0 }];
      await openForm();
      addWasher(2);
      fireEvent.click(await screen.findByRole('radio', { name: 'Stoktan düş' }));
      review();

      expect(screen.getByText('En fazla 0 adet çıkılabilir.')).toBeInTheDocument();
      expect(screen.queryByRole('button', { name: /Onayla/ })).not.toBeInTheDocument();
    });

    test('elle düşülmüş ürünün makbuzdaki adedi artı düğmesiyle artırılır', async () => {
      corrections = [correction];
      await openForm();
      fireEvent.click(screen.getByRole('button', { name: 'Buzdolabı Y adedini artır' }));
      expect(screen.getByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
      fireEvent.click(await recordOnly());
      review();
      expect(await effect()).toHaveTextContent('1 adet yalnızca makbuza yazılır, stok değişmez');
    });

    describe('siparişin teslimde düşmüş adedi', () => {
      const delivered = (units, productId = 5) => [
        {
          orderId: 4,
          status: 'DELIVERED',
          lines: [{ productId, remaining: units, warehouseName: 'Emanet', deductedByOrder: units }],
        },
      ];

      beforeEach(() => {
        transfer.orderId = 4;
        Object.assign(transfer.items[0], { orderQuantity: 2, deductedByOrder: 2 });
        orderShare = delivered(1);
      });

      test('makbuz o adede kadar artırılır ve stok oynamaz', async () => {
        await openForm();
        expect(axios.post.mock.calls[0]).toEqual([
          '/api/stock-transfers/order-suggestions',
          { orderId: 4, includeDelivered: true },
        ]);
        setQuantity(3);
        expect(screen.queryByText(/En fazla/)).not.toBeInTheDocument();
        expect(
          screen.getByText('Eklenen 1 adet bu sipariş teslim edilirken stoktan düşmüştü.')
        ).toBeInTheDocument();
        review();

        expect(await effect()).toHaveTextContent('1 adet yalnızca makbuza yazılır, stok değişmez');
        expect(screen.queryByText(/stoktan düşer/)).not.toBeInTheDocument();
      });

      test('fişi olmayan makbuzda da sayılır; aşan adet kaydedilmez', async () => {
        transfer.paperSlipNo = null;
        await openForm();
        const increase = screen.getByRole('button', { name: 'Buzdolabı Y adedini artır' });
        fireEvent.click(increase);
        expect(screen.getByLabelText('Buzdolabı Y adedi')).toHaveValue(3);
        expect(increase).toBeDisabled();
        setQuantity(4);
        expect(screen.getByText('En fazla 3 adet çıkılabilir.')).toBeInTheDocument();
      });

      test('fişi olmayan makbuza siparişin başka ürünü o adede kadar eklenir', async () => {
        transfer.paperSlipNo = null;
        orderShare = delivered(2, 8);
        await openForm();
        addWasher(3);
        expect(screen.getByText(/en fazla adet: 2/)).toBeInTheDocument();
        addWasher(2);
        review();

        expect(await screen.findByRole('row', { name: /Çamaşır Makinesi X/ })).toHaveTextContent(
          '2 adet yalnızca makbuza yazılır, stok değişmez'
        );
      });
    });
  });
});
