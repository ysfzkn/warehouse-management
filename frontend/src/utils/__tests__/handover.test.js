import { availableAfterClaim, claimsInWarehouse, keepSelection, needsOrderDecision } from '../handover';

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
