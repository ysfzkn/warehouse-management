import {
  DEDUCT,
  RECORD_ONLY,
  allowsShortage,
  availableAfterClaim,
  claimsInWarehouse,
  keepSelection,
  needsOrderDecision,
  ordersHolding,
  planCorrection,
  planLines,
  reservedClaimsInWarehouse,
  shortagesOf,
  slipNoProblem,
  toAcknowledgements,
  unitsDeductedByOrder,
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

describe('siparişin tesliminde düşmüş adet', () => {
  const lines = [
    { productId: 5, remaining: 3, warehouseName: 'Merkez', deductedByOrder: 2 },
    { productId: 5, remaining: 1, warehouseName: 'Şube', deductedByOrder: 1 },
  ];

  test('ayrılmış mal sayılmaz, ürün başına bütün depolar toplanır', () => {
    expect(reservedClaimsInWarehouse({ lines }, 'Merkez')).toEqual({ 5: 1 });
    expect(unitsDeductedByOrder({ lines })).toEqual({ 5: 3 });
    expect(unitsDeductedByOrder(undefined)).toEqual({});
  });

  test('malı düşmüş sipariş, eksik ürünü ayırmış görünmez', () => {
    const held = [order(1, { lines: [lines[1]] }), order(2, { lines: [lines[0]] })];
    expect(ordersHolding({ productId: 5, warehouseName: 'Şube' }, held)).toEqual([]);
    expect(ordersHolding({ productId: 5, warehouseName: 'Merkez' }, held)).toMatchObject([
      { orderId: 2, units: 1 },
    ]);
  });
});

describe('planLines', () => {
  const slip = (decisions = {}, corrected = [5]) => ({
    decisionOf: (lineId) => decisions[lineId] || null,
    correctionsOf: (productId) => (corrected.includes(productId) ? [{ productId }] : []),
  });
  const line = (stockId, quantity) => ({ stockId, productId: 5, quantity });

  test('tamamı teslimde düşmüş ürün kilitlidir, sorulmaz ve stoktan düşmez', () => {
    expect(planLines([line(10, 1), line(11, 1)], { 5: 2 }, slip())).toMatchObject([
      { locked: true, stockDecision: RECORD_ONLY, undecided: false, leaving: 0 },
      { locked: true, stockDecision: RECORD_ONLY, undecided: false, leaving: 0 },
    ]);
  });

  test('bir kısmı düşmüşse seçim kullanıcınındır', () => {
    expect(planLines([line(10, 3)], { 5: 2 }, slip())).toMatchObject([
      { locked: false, undecided: true, deductedByOrder: 2, leaving: 1 },
    ]);
    expect(planLines([line(10, 3)], { 5: 2 }, slip({}, []))).toMatchObject([
      { undecided: false, leaving: 1 },
    ]);
  });

  test('düşmüş adet önce stoktan düşecek kaleme sayılır', () => {
    const decisions = slip({ 10: RECORD_ONLY, 11: DEDUCT });
    expect(planLines([line(10, 2), line(11, 2)], { 5: 2 }, decisions)).toMatchObject([
      { deductedByOrder: 0, leaving: 0 },
      { deductedByOrder: 2, leaving: 0 },
    ]);
  });
});

describe('planCorrection', () => {
  const written = (quantity, extra) => ({
    original: true,
    productId: 5,
    originalQuantity: 2,
    quantity,
    ...extra,
  });
  const plan = (line, sameWarehouse = true, decision = null) =>
    planCorrection([line], sameWarehouse, () => decision)[0];

  test('sıradan kalemde yalnızca fark stoğa yansır', () => {
    expect(plan(written(3))).toMatchObject({ before: 2, after: 3, added: 1, asked: true });
    expect(plan(written(1))).toMatchObject({ before: 2, after: 1, added: 0, asked: false });
    expect(plan(written(2, { removed: true }))).toMatchObject({ before: 2, after: 0 });
  });

  test('yalnızca makbuza yaz, eklenen adet kadardır', () => {
    expect(plan(written(3), true, RECORD_ONLY)).toMatchObject({ before: 2, after: 2, silentAfter: 1 });
    expect(plan(written(1), true, RECORD_ONLY)).toMatchObject({ after: 1, silentAfter: 0 });
  });

  test('stoktan hiç düşmemiş kalem öyle kalır; bir kısmı düştüyse fark düşen kısma işler', () => {
    expect(plan(written(5, { untouchedQuantity: 2 }))).toMatchObject({ before: 0, after: 0, asked: false });
    expect(plan(written(3, { untouchedQuantity: 1 }))).toMatchObject({ before: 1, after: 2, asked: false });
    expect(plan(written(1, { untouchedQuantity: 1 }))).toMatchObject({ before: 1, after: 0, silentAfter: 1 });
  });

  test('başka depoya geçen, stoktan düşmemiş kalem oradan düşer', () => {
    expect(plan(written(2, { untouchedQuantity: 2 }), false)).toMatchObject({
      before: 0,
      after: 2,
      asked: true,
    });
    expect(plan(written(2, { orderQuantity: 2, deductedByOrder: 2 }), false)).toMatchObject({
      before: 0,
      after: 0,
      asked: false,
    });
  });

  test('azaltırken önce siparişin olmayan adet, sonra tesliminde düşen, en son payı bırakılır', () => {
    const line = { originalQuantity: 4, orderQuantity: 3, deductedByOrder: 1 };
    expect(plan(written(3, line))).toMatchObject({ before: 3, after: 2, silentAfter: 1 });
    expect(plan(written(2, line))).toMatchObject({ after: 2, silentAfter: 0 });
    expect(plan(written(1, line))).toMatchObject({ after: 1, silentAfter: 0 });
  });

  describe('bağlı siparişin henüz makbuza yazılmamış adedi', () => {
    const share = (remaining, deductedByOrder) => ({
      lines: [{ productId: 5, remaining, deductedByOrder, warehouseName: 'Emanet' }],
    });
    // Makbuzdaki iki adedin ikisi de siparişin payını kapatmıştır.
    const linked = (quantity) => written(quantity, { orderQuantity: 2 });
    const planLinked = (line, orderShare, fromPaperSlip = false) =>
      planCorrection([line], true, () => null, { orderShare, fromPaperSlip })[0];

    test('teslimde düşmüşse eklenen adet yeniden düşmez, aşanı düşer', () => {
      expect(planLinked(linked(3), share(1, 1))).toMatchObject({ after: 2, silentAfter: 1, added: 0 });
      expect(planLinked(linked(4), share(1, 1))).toMatchObject({ after: 3, silentAfter: 1, added: 1 });
      expect(planLinked(linked(2), share(1, 1))).toMatchObject({ after: 2, silentAfter: 0 });
    });

    test('geri gelip yeniden ayrılmış mal varken fiş önce teslimle, makbuz önce o malla eşleşir', () => {
      expect(planLinked(linked(3), share(2, 1), true)).toMatchObject({ silentAfter: 1, added: 0 });
      expect(planLinked(linked(3), share(2, 1), false)).toMatchObject({ silentAfter: 0, added: 1 });
      expect(planLinked(linked(4), share(2, 1), false)).toMatchObject({ silentAfter: 1, added: 1 });
    });

    test('bir kalem azalıp öbürü artınca yalnızca toplam artış teslimle eşleşir', () => {
      const lines = [linked(1), { productId: 5, originalQuantity: 0, quantity: 2 }];
      const plans = planCorrection(lines, true, () => null, { orderShare: share(3, 3) });
      expect(plans.map((plan) => plan.silentAfter)).toEqual([0, 1]);
    });
  });
});

test('fiş numarası en az bir harf ya da rakam ister', () => {
  expect(slipNoProblem('')).not.toBe('');
  expect(slipNoProblem('-/.')).not.toBe('');
  expect(slipNoProblem('Ş 7')).toBe('');
});
