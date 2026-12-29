import {
  allowsShortage,
  availableAfterClaim,
  claimsInWarehouse,
  keepSelection,
  needsOrderDecision,
  ordersHolding,
  shortagesOf,
  toAcknowledgements,
  unitsHeld,
  unitsShort,
  unopenedRow,
} from '../handover';

/**
 * Makbuz formu, siparişe ayrılmış malı "yok" gösterdiği için müşterinin kendi malı bile
 * çıkarılamıyordu. Kullanılabilir adet sunucunun kuralıyla aynı hesaplanmalı ve verilmiş bir
 * sipariş kararı, dayandığı ürün ya da telefon değişince sessizce geçerli kalmamalı.
 */

const row = (extra) => ({ id: 10, quantity: 1, reservedQuantity: 1, product: { id: 5 }, ...extra });
const order = (orderId, extra) => ({ orderId, linkable: true, phoneMatches: false, lines: [], ...extra });

describe('availableAfterClaim', () => {
  test('siparişin payı kalan adede eklenir', () => {
    expect(availableAfterClaim(row(), [], {})).toBe(0);
    expect(availableAfterClaim(row(), [], { 5: 1 })).toBe(1);
    expect(availableAfterClaim(row(), [], { 6: 1 })).toBe(0);
  });

  test('emanete ayrılan ve makbuza eklenen adet düşülür', () => {
    const stock = row({ quantity: 9, reservedQuantity: 2, consignedQuantity: 3 });
    const items = [
      { stockId: '10', quantity: 1 },
      { stockId: 11, quantity: 4 },
    ];
    expect(availableAfterClaim(stock, items, { 5: 2 })).toBe(5);
  });

  test('pay, satırda gerçekten ayrılmış duran adetten fazla sayılmaz', () => {
    expect(availableAfterClaim(row({ quantity: 4, reservedQuantity: 1 }), [], { 5: 3 })).toBe(4);
  });
});

describe('claimsInWarehouse', () => {
  test('yalnızca o depodaki paylar sayılır', () => {
    const lines = [
      { productId: 5, remaining: 2, warehouseName: 'Merkez' },
      { productId: 5, remaining: 1, warehouseName: 'Şube' },
      { productId: 6, remaining: 4, warehouseName: 'Merkez' },
    ];
    expect(claimsInWarehouse({ lines }, 'Merkez')).toEqual({ 5: 2, 6: 4 });
    expect(claimsInWarehouse(null, 'Merkez')).toEqual({});
  });
});

describe('needsOrderDecision', () => {
  test('telefon eşleşiyorsa seçim yapılmadan kaydedilemez', () => {
    expect(needsOrderDecision([order(1, { phoneMatches: true })], null)).toBe(true);
    expect(needsOrderDecision([order(1)], null)).toBe(false);
    expect(needsOrderDecision([], null)).toBe(false);
  });

  test('"Siparişe bağlama" geçerli bir seçimdir', () => {
    const suggestions = [order(1, { phoneMatches: true })];
    expect(needsOrderDecision(suggestions, { declined: true })).toBe(false);
    expect(needsOrderDecision(suggestions, { orderId: 1 })).toBe(false);
  });
});

describe('keepSelection', () => {
  const chosen = { orderId: 1 };
  const declined = { declined: true };

  test('listeden çıkan ya da artık bağlanamayan sipariş bırakılır', () => {
    expect(keepSelection(chosen, [], [order(1)], true)).toBe(chosen);
    expect(keepSelection(chosen, [], [order(2)], true)).toBeNull();
    expect(keepSelection(chosen, [], [order(1, { linkable: false })], true)).toBeNull();
  });

  test('telefonu artık eşleşmeyen sipariş bırakılır', () => {
    expect(keepSelection(chosen, [1], [order(1)], true)).toBeNull();
  });

  test('telefon yazılırken eşleşme aranmaz', () => {
    expect(keepSelection(chosen, [1], [order(1)], false)).toBe(chosen);
  });

  test('sonradan eşleşen sipariş, bağlamama kararını ve başka siparişi yeniden sordurur', () => {
    const matching = order(2, { phoneMatches: true });
    expect(keepSelection(declined, [], [matching], true)).toBeNull();
    expect(keepSelection(chosen, [], [order(1), matching], true)).toBeNull();
    expect(keepSelection(declined, [2], [matching], true)).toBe(declined);
    expect(keepSelection(chosen, [1], [order(1, { phoneMatches: true }), matching], true)).toBe(chosen);
  });
});

/**
 * Stok yetmeyince makbuz kesilemiyordu. Eksik adet sunucunun kuralıyla aynı hesaplanmalı ve onay,
 * kullanıcının gördüğü sayıyı taşımalı; yoksa görülmeyen bir eksik onaylanmış olur.
 */
describe('eksik', () => {
  const shortage = (extra) => ({
    stockId: 10,
    productId: 5,
    warehouseName: 'Merkez',
    available: 0,
    requested: 2,
    shortage: 2,
    onShelf: 0,
    ...extra,
  });

  test('onay, sunucunun bildirdiği adetleri satır satır geri gönderir', () => {
    expect(toAcknowledgements([shortage(), shortage({ stockId: null, productId: 6, shortage: 1 })])).toEqual([
      { productId: 5, quantity: 2 },
      { productId: 6, quantity: 1 },
    ]);
  });

  test('yalnızca eksik onayı isteyen yanıt eksik sayılır', () => {
    const answer = (data) => ({ response: { status: 409, data } });
    const shortages = [shortage()];
    expect(shortagesOf(answer({ errorCode: 'STOCK_006', shortages }))).toBe(shortages);
    expect(shortagesOf(answer({ errorCode: 'TRANSFER_011' }))).toBeNull();
    expect(shortagesOf(answer({ errorCode: 'STOCK_006' }))).toBeNull();
    expect(shortagesOf(new Error('ağ'))).toBeNull();
  });

  test('eksideki satırda istenen adedin tamamı eksiktir, eski eksi yeniden sayılmaz', () => {
    expect(unitsShort(-3, 2)).toBe(2);
    expect(unitsShort(1, 3)).toBe(2);
    expect(unitsShort(3, 3)).toBe(0);
  });

  test('emanet depodan eksiğe düşülemez, deposu belli değilse de', () => {
    expect(allowsShortage({ warehouseType: 'STANDART' })).toBe(true);
    expect(allowsShortage({ warehouseType: 'EMANET_DEPO' })).toBe(false);
    expect(allowsShortage(undefined)).toBe(false);
  });

  test('depoda kaydı olmayan ürünün kalanı 0 adetten hesaplanır', () => {
    const unopened = unopenedRow({ id: 5 }, { name: 'Merkez' });
    const items = [
      { stockId: null, productId: 5, quantity: 2 },
      { stockId: null, productId: 6, quantity: 7 },
      { stockId: 10, productId: 5, quantity: 4 },
    ];
    expect(availableAfterClaim(unopened, items, {})).toBe(-2);
  });

  test('raftaki malı tutan sipariş, o üründen o depoda ayırdığı adetle bulunur', () => {
    const line = { productId: 5, remaining: 2, warehouseName: 'Merkez' };
    const holder = order(1, {
      lines: [line, { ...line, remaining: 1 }, { ...line, productId: 6, remaining: 7 }],
    });
    const elsewhere = order(2, { lines: [{ ...line, warehouseName: 'Şube' }] });
    const otherProduct = order(3, { lines: [{ ...line, productId: 6 }] });
    const all = [elsewhere, holder, otherProduct];
    expect(ordersHolding(shortage({ onShelf: 2 }), all)).toEqual([{ ...holder, units: 3 }]);
  });

  test('raftaki malın başkasına ayrılmış kısmı, kullanılabilir adet dışında kalandır', () => {
    expect(unitsHeld(shortage({ onShelf: 2 }))).toBe(2);
    expect(unitsHeld(shortage({ onShelf: 5, available: 2 }))).toBe(3);
    expect(unitsHeld(shortage({ onShelf: 1, available: 1 }))).toBe(0);
    expect(unitsHeld(shortage({ onShelf: 0, available: -3 }))).toBe(0);
  });
});
