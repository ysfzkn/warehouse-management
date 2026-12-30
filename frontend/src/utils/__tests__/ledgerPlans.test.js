import {
  checkPlan,
  dueText,
  instalmentsOf,
  moveDueDate,
  planRowsOf,
  readPlanAddress,
  reminderUrl,
  whatsappNumber,
  writePlanAddress,
} from '../ledgerPlans';

const SETUP = { branches: [{ id: 1 }, { id: 2 }] };
const read = (query) => readPlanAddress(new URLSearchParams(query), SETUP);
const rowsOf = (...lines) =>
  planRowsOf(
    lines.map(([dueDate, amount, paid = 0, state = 'WAITING'], index) => ({
      seq: index + 1,
      dueDate,
      amount,
      paid,
      state,
    }))
  );
const dates = (rows) => rows.map(({ dueDate }) => dueDate);

describe('adres', () => {
  test('boş adres açık planlardır ve adrese yazılmaz', () => {
    expect(read('')).toEqual({ state: 'OPEN', q: '', branchId: null, page: 0, planId: null });
    expect(writePlanAddress(read('')).toString()).toBe('');
  });

  test('geçerli değerler gidip gelir', () => {
    const query = 'state=OVERDUE&q=ay%C5%9Fe&branchId=2&page=3&plan=70';
    expect(writePlanAddress(read(query)).toString()).toBe(query);
  });

  test('anlaşılmayan değer ve görülmeyen mağaza düşer', () => {
    expect(read('state=HEPSI&branchId=9&page=-1&plan=abc')).toEqual(read(''));
  });
});

describe('WhatsApp hatırlatması', () => {
  test.each([
    ['0555 123 45 67', '905551234567'],
    ['555 123 45 67', '905551234567'],
    ['+90 (555) 123 45 67', '905551234567'],
    ['905551234567', '905551234567'],
    ['0090 555 123 45 67', '905551234567'],
    ['+49 1512 3456789', '4915123456789'],
  ])('%s → %s', (phone, number) => {
    expect(whatsappNumber(phone)).toBe(number);
  });

  // Son on hanesi alınsaydı müşterinin borcu tanımadığı birine giderdi.
  test.each([[null], [''], ['123 45 67'], ['4915123456789'], ['0555 123 45 678']])(
    'ülkesi ya da uzunluğu belirsiz numara tahmin edilmez: %s',
    (phone) => {
      expect(whatsappNumber(phone)).toBeNull();
    }
  );

  const PLAN = {
    customerName: 'Ayşe & Can',
    customerPhone: '05551234567',
    branchName: 'Merkez',
    nextDueDate: '2027-01-15',
    nextDueAmount: 1000,
    overdueAmount: 0,
  };
  const messageOf = (plan) => new URL(reminderUrl(plan)).searchParams.get('text');

  test('mesajda ad, tutar ve vade yazar', () => {
    expect(reminderUrl(PLAN)).toMatch(/^https:\/\/wa\.me\/905551234567\?text=/);
    expect(messageOf(PLAN)).toContain('Sayın Ayşe & Can,\n15.01.2027 vadeli ₺1.000,00 tutarındaki');
    expect(messageOf(PLAN)).not.toContain('Vadesi geçen');
  });

  test('birden çok taksit geciktiyse toplamı da yazar', () => {
    expect(messageOf({ ...PLAN, overdueAmount: 3000 })).toContain('toplamı ₺3.000,00');
  });

  test('telefon ya da ödenecek taksit yoksa bağlantı yoktur', () => {
    expect(reminderUrl({ ...PLAN, customerPhone: null })).toBeNull();
    expect(reminderUrl({ ...PLAN, nextDueDate: null })).toBeNull();
  });
});

test.each([
  [{ nextDueDate: '2026-12-18', overdueDays: 12 }, '12 gün gecikti'],
  [{ nextDueDate: '2026-12-30', overdueDays: 0 }, 'Bugün'],
  [{ nextDueDate: '2027-01-30', overdueDays: 0 }, ''],
])('vadenin durumu %j', (plan, text) => {
  expect(dueText(plan, '2026-12-30')).toBe(text);
});

describe('vade kaydırma', () => {
  test('aydan aya giden plan aydan aya kalır, ay sonu 31’e döner', () => {
    const rows = rowsOf(['2026-12-31', 1], ['2027-01-31', 1], ['2027-02-28', 1], ['2027-03-31', 1]);
    expect(dates(moveDueDate(rows, 0, '2027-01-31', true))).toEqual([
      '2027-01-31',
      '2027-02-28',
      '2027-03-31',
      '2027-04-30',
    ]);
  });

  // Şubat 30 çekmez; oradan kaydırınca plan düzensiz sanılıp vadeler gün gün kaymamalı.
  test('şubattan kaydırılan ay sonu planı da aydan aya kalır', () => {
    const rows = rowsOf(['2027-01-30', 1], ['2027-02-28', 1], ['2027-03-30', 1], ['2027-04-30', 1]);
    expect(dates(moveDueDate(rows, 1, '2027-03-05', true))).toEqual([
      '2027-01-30',
      '2027-03-05',
      '2027-04-05',
      '2027-05-05',
    ]);
  });

  test('düzensiz planda her vade aynı gün sayısı kadar kayar, öncekiler yerinde kalır', () => {
    const rows = rowsOf(['2027-01-05', 1], ['2027-01-10', 1], ['2027-01-17', 1], ['2027-03-01', 1]);
    expect(dates(moveDueDate(rows, 1, '2027-01-12', true))).toEqual([
      '2027-01-05',
      '2027-01-12',
      '2027-01-19',
      '2027-03-03',
    ]);
  });

  test('kapalıyken yalnızca o vade değişir', () => {
    const rows = rowsOf(['2027-01-15', 1], ['2027-02-15', 1]);
    expect(dates(moveDueDate(rows, 0, '2027-01-20', false))).toEqual(['2027-01-20', '2027-02-15']);
  });

  // Tarih alanı yıl yazılırken "0002-01-20" verir; sonrakiler o ara değerden hesaplanmamalı.
  test('yıl elle yazılırken ara değerler sonrakileri bozmaz', () => {
    const rows = rowsOf(['2027-01-15', 1], ['2027-02-15', 1]);
    const typed = ['0002-01-20', '0020-01-20', '', '2027-01-20'].reduce(
      (now, date) => moveDueDate(now, 0, date, true),
      rows
    );
    expect(dates(typed)).toEqual(['2027-01-20', '2027-02-20']);
  });
});

describe('plan denetimi', () => {
  test('kuruşlu tutarlar tam tutar', () => {
    const rows = rowsOf(['2027-01-15', 0.1], ['2027-02-15', 0.2]);
    expect(checkPlan(rows, 0.3)).toMatchObject({ sum: 0.3, difference: 0, any: false });
    expect(instalmentsOf(rows)).toEqual([
      { dueDate: '2027-01-15', amount: 0.1 },
      { dueDate: '2027-02-15', amount: 0.2 },
    ]);
  });

  test('toplamın farkı ve okunamayan tutar', () => {
    const rows = rowsOf(['2027-01-15', 100], ['2027-02-15', 50]);
    expect(checkPlan(rows, 200)).toMatchObject({ difference: -50, any: true });
    const broken = [{ ...rows[0], amount: 'yüz' }, rows[1]];
    expect(checkPlan(broken, 150)).toMatchObject({ sum: null, difference: null, any: true });
  });

  test('vadeler artmalı ve ilk günden önce olmamalı', () => {
    const rows = rowsOf(['2026-12-01', 1], ['2026-12-01', 1]);
    const [first, second] = checkPlan(rows, 2, '2026-12-20').rows;
    expect(first.dueDate).toMatch('20.12.2026 tarihinden önce olamaz');
    expect(second.dueDate).not.toBe('');
    expect(checkPlan(rows, 2).rows.map(({ dueDate }) => dueDate)).toEqual([
      '',
      'Vade, önceki taksitten sonra olmalı.',
    ]);
  });

  test('kısmi ödenen taksit ödenenden küçük olamaz, tamamen ödenen denetlenmez', () => {
    const rows = rowsOf(['2026-10-01', 100, 100, 'PAID'], ['2026-11-01', 100, 40, 'OVERDUE']);
    rows[1].amount = '30';
    const check = checkPlan(rows, 130, '2026-12-01');
    expect(check.rows[0]).toEqual({ dueDate: '', amount: '' });
    expect(check.rows[1].amount).toMatch('₺40,00 kadarı ödendi');
  });
});
