import { readFilters, writeFilters } from '../ledgerFilters';

const store = (id, registers) => ({ id, name: `Mağaza ${id}`, active: true, registers });
const SETUP = {
  branches: [store(1, [{ id: 11 }, { id: 12 }]), store(2, [{ id: 21 }])],
  banks: [{ id: 5 }],
  categories: [{ id: 8 }],
};
const read = (query, me = { admin: false }) => readFilters(new URLSearchParams(query), { me, setup: SETUP });

const ALL = {
  from: '2026-12-01',
  to: '2026-12-28',
  branchId: 1,
  registerId: 12,
  type: 'EXPENSE',
  method: 'CARD',
  bankId: 5,
  categoryId: 8,
  createdBy: 'ayşe & co',
  q: 'ışık %50',
  unchecked: true,
  includeCancelled: true,
};

test('bütün süzgeçler adrese yazılıp aynı değerlerle geri okunur, id sayıdır', () => {
  expect(read(writeFilters(ALL).toString())).toEqual(ALL);
});

test('boş süzgeç adreste iz bırakmaz', () => {
  expect(writeFilters({}).toString()).toBe('');
  expect(read('')).toEqual({});
  expect(read('from=&to=&branchId=&type=&q=%20&createdBy=&includeCancelled=')).toEqual({});
});

test.each([
  ['bilinmeyen tür', 'type=GIFT'],
  ['küçük harfli tür', 'type=sale'],
  ['nesnenin kendi alanı', 'type=constructor&method=toString'],
  ['bilinmeyen ödeme şekli', 'method=CHEQUE'],
  ['sayı olmayan id', 'branchId=1abc&bankId=5.0&categoryId=-8&registerId=0x0b'],
  ['görülmeyen mağaza, kasa, banka ve tür', 'branchId=9&registerId=99&bankId=9&categoryId=9'],
  ['bozuk tarih', 'from=28.12.2026&to=2026-13-01'],
  ['takvimde olmayan gün', 'from=2026-02-30'],
  ['yarım yıl', 'from=0002-12-01'],
  ['başka bir şey', 'includeCancelled=1&unchecked=evet&size=5000&page=2&x=y'],
])('%s yok sayılır: %s', (_, query) => {
  expect(read(query)).toEqual({});
});

test('kötü değer yanındaki geçerli süzgeci bozmaz', () => {
  expect(read('type=GIFT&bankId=5')).toEqual({ bankId: 5 });
});

test('seçili mağazada olmayan kasa düşer', () => {
  expect(read('branchId=1&registerId=21')).toEqual({ branchId: 1 });
  expect(read('registerId=21')).toEqual({ registerId: 21 });
});

test.each(['OPENING_RECEIVABLE', 'BANK_TRANSFER'])('%s yalnızca yöneticinin süzgecidir', (type) => {
  expect(read(`type=${type}`)).toEqual({});
  expect(read(`type=${type}`, { admin: true })).toEqual({ type });
});

test('taksitli satış ve tahsilat süzülebilir', () => {
  expect(read('type=INSTALMENT_COLLECTION')).toEqual({ type: 'INSTALMENT_COLLECTION' });
  expect(read('type=SALE&method=INSTALMENT')).toEqual({ type: 'SALE', method: 'INSTALMENT' });
});

test('bankadan ödenen gider havaleden ayrı süzülür', () => {
  expect(read('type=EXPENSE&method=BANK')).toEqual({ type: 'EXPENSE', method: 'BANK' });
  expect(read('type=EXPENSE&method=TRANSFER')).toEqual({ type: 'EXPENSE', method: 'TRANSFER' });
});

test('uzun arama kısaltılır', () => {
  expect(read(`q=${'a'.repeat(5000)}`).q).toHaveLength(100);
});
