import {
  canSettle,
  commissionText,
  countText,
  deductionText,
  expectedPayout,
  saleTitle,
  settlementGross,
  sumAmounts,
} from '../ledgerSettlements';

test('tutarlar kuruşla toplanır, kayan nokta artığı kalmaz', () => {
  expect(sumAmounts([0.1, 0.2])).toBe(0.3);
  expect(sumAmounts([18400.1, 20250.2, 0.2])).toBe(38650.5);
  expect(sumAmounts([])).toBe(0);
  expect(settlementGross({ amount: 0.1, commission: 0.2, refundDeducted: 0.3 })).toBe(0.6);
});

test('kesinti oranıyla yazılır', () => {
  expect(commissionText({ commission: 650.5, rate: 1.68 })).toBe('₺650,50 (%1,68)');
  expect(commissionText({ commission: 0, rate: 0 })).toBe('₺0,00');
  expect(deductionText({ commission: 650.5, rate: 1.68 })).toBe('-₺650,50 (%1,68)');
  expect(deductionText({ commission: 0, rate: 0 })).toBe('₺0,00');
});

test('beklenen: girilmemiş kesinti tam tutar sayılır, girilmiş sıfır girilmiştir', () => {
  const [cut, none, zero] = [200, null, 0].map((expectedCommission) => ({
    amount: 1000.1,
    expectedCommission,
  }));
  expect(expectedPayout([cut, none])).toEqual({ net: 1800.2, missing: 1 });
  expect(expectedPayout([zero])).toEqual({ net: 1000.1, missing: 0 });
  expect(expectedPayout([none])).toBeNull();
  expect(expectedPayout([])).toBeNull();
});

test('bekleyen kayıtların adı ve sayısı', () => {
  const collection = { type: 'INSTALMENT_COLLECTION', customerName: 'Ayşe Yılmaz', description: 'Not' };
  expect(saleTitle(collection)).toBe('Ayşe Yılmaz, taksit tahsilatı');
  expect(saleTitle({ type: 'INSTALMENT_COLLECTION' })).toBe('Taksit tahsilatı');
  expect(saleTitle({ type: 'SALE', description: 'Koltuk', customerName: 'Ali Kaya' })).toBe(
    'Koltuk, Ali Kaya'
  );
  expect(saleTitle({ type: 'SALE' })).toBe('Satış');
  expect(countText([])).toBe('0 satış');
  expect(countText([{ type: 'SALE' }, collection])).toBe('1 satış ve 1 taksit tahsilatı');
  expect(countText([collection])).toBe('1 taksit tahsilatı');
});

test.each([
  ['yönettiği mağazanın satışı', { admin: false, levels: { 1: 'MANAGE' } }, 1, true],
  ['yalnızca kayıt girdiği mağaza', { admin: false, levels: { 1: 'RECORD' } }, 1, false],
  ['yalnızca gördüğü mağaza', { admin: false, levels: { 1: 'MANAGE', 2: 'VIEW' } }, 2, false],
  ['mağazasız devreden alacak', { admin: false, levels: { 1: 'MANAGE' } }, null, false],
  ['yönetici, devreden alacak', { admin: true, levels: {} }, null, true],
])('%s ödemeye seçilebilir mi', (_, me, branchId, expected) => {
  expect(canSettle(me)({ branchId })).toBe(expected);
});
