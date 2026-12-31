import fs from 'fs';
import path from 'path';
import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import InstalmentsPage from '../InstalmentsPage';
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-30';
const STYLES = fs.readFileSync(path.join(__dirname, '../gunluk-taksit.css'), 'utf8');
const PAGES = [{ path: '/gunluk/taksitler', label: 'Tahsilat', Page: InstalmentsPage }];
const store = (id, name, level = 'MANAGE') => ({
  id,
  name,
  active: true,
  level,
  registers: [{ id: id * 10 + 1, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
});
/** 12.000 satış, 2.000 peşinat; ilk 2.000'lik taksit ödendi, ikincinin 1.000'i. */
const ROW = {
  planId: 70,
  type: 'SALE',
  date: '2026-10-10',
  customerName: 'Ayşe Yılmaz',
  customerPhone: '0555 123 45 67',
  description: 'Köşe koltuk',
  branchId: 1,
  branchName: 'Merkez',
  total: 12000,
  collected: 5000,
  remaining: 7000,
  instalmentCount: 5,
  paidCount: 1,
  nextDueDate: '2026-12-18',
  nextDueAmount: 1000,
  overdueAmount: 1000,
  overdueDays: 12,
};
const entry = (id, extra) => ({
  id,
  type: 'INSTALMENT_COLLECTION',
  method: 'CASH',
  planId: 70,
  date: '2026-12-01',
  createdAt: '2026-12-01T10:15:30',
  createdBy: 'ayse',
  amount: 3000,
  branchId: 1,
  branchName: 'Merkez',
  registerId: 11,
  registerName: 'Ana Kasa',
  counterRegisterId: null,
  bankId: null,
  bankName: null,
  customerName: 'Ayşe Yılmaz',
  customerPhone: null,
  expectedCommission: null,
  description: null,
  cancelledAt: null,
  editable: true,
  lockReason: null,
  version: 2,
  ...extra,
});
const line = (seq, dueDate, amount, paid, state) => ({ seq, dueDate, amount, paid, state });
const DETAIL = {
  entry: entry(70, { type: 'SALE', method: 'INSTALMENT', amount: 12000, date: '2026-10-10', version: 4 }),
  row: ROW,
  instalments: [
    line(0, '2026-10-10', 2000, 2000, 'PAID'),
    line(1, '2026-11-18', 2000, 2000, 'PAID'),
    line(2, '2026-12-18', 2000, 1000, 'OVERDUE'),
    line(3, '2027-01-18', 2000, 0, 'WAITING'),
    line(4, '2027-02-18', 2000, 0, 'WAITING'),
    line(5, '2027-03-18', 2000, 0, 'WAITING'),
  ],
  collections: [entry(90)],
  collectable: true,
  reschedulable: true,
};
const TOTALS = { receivable: 50000, overdue: 4000, dueThisMonth: 6000, openCount: 8, overdueCount: 3 };
const pageOf = (content, extra) => ({
  content,
  totalPages: 1,
  totalElements: content.length,
  metadata: { totals: TOTALS },
  ...extra,
});
const refused = (status, errorCode, message) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });

const as = (extra) =>
  ledgerApi.me.mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: TODAY, ...extra });
const Address = () => <p data-testid="address">{useLocation().search}</p>;
const show = async (query = '') => {
  render(
    <MemoryRouter initialEntries={[`/gunluk/taksitler${query}`]}>
      <AdminToastProvider>
        <GunlukLayout pages={PAGES} />
      </AdminToastProvider>
      <Address />
    </MemoryRouter>
  );
  await screen.findByRole('heading', { level: 1 });
  await waitFor(() => expect(screen.queryByText(/^(Yükleniyor|Yenileniyor)…$/)).not.toBeInTheDocument());
};
const address = () => screen.getByTestId('address').textContent;
const button = (name) => screen.getByRole('button', { name });
const press = (name) => act(async () => void fireEvent.click(button(name)));
const write = (label, value) =>
  act(async () => void fireEvent.change(screen.getByLabelText(label), { target: { value } }));
const lastPlans = () => ledgerApi.plans.mock.calls.at(-1)[0];
const planRow = () =>
  within(screen.getByRole('region', { name: 'Taksit planları' })).getAllByRole('listitem')[0];
const window_ = (name) => screen.getByRole('dialog', { name });

beforeEach(() => {
  Element.prototype.scrollIntoView = jest.fn();
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  [
    'me',
    'setup',
    'day',
    'entries',
    'plans',
    'plan',
    'reschedulePlan',
    'createEntry',
    'updateEntry',
    'entryHistory',
    'customers',
  ].forEach((name) => jest.spyOn(ledgerApi, name).mockResolvedValue([]));
  as();
  ledgerApi.setup.mockResolvedValue({
    branches: [store(1, 'Merkez'), store(2, 'Çarşı')],
    banks: [],
    categories: [],
  });
  ledgerApi.day.mockResolvedValue({ registers: [] });
  ledgerApi.entries.mockResolvedValue(pageOf([]));
  ledgerApi.plans.mockResolvedValue(pageOf([ROW]));
  ledgerApi.plan.mockResolvedValue(DETAIL);
  ledgerApi.reschedulePlan.mockResolvedValue(DETAIL);
  ledgerApi.createEntry.mockImplementation(async (body) => entry(91, body));
});

describe('liste', () => {
  test('açık planlar istenir; toplamlar sunucudan gelir', async () => {
    await show();
    expect(lastPlans()).toEqual({ state: 'OPEN', page: 0 });
    const totals = screen.getByRole('region', { name: 'Taksit toplamları' });
    expect(totals).toHaveTextContent('Toplam alacak₺50.000,008 açık planın kalanı');
    expect(totals).toHaveTextContent('Gecikmiş₺4.000,003 planda vadesi geçti');
    expect(totals).toHaveTextContent('Bu ay beklenen₺6.000,00');
  });

  test('satırda ne satıldığı, ödenen taksit, sıradaki vade ve gecikme yazar', async () => {
    await show();
    expect(planRow()).toHaveTextContent('Köşe koltuk · Merkez · 10 Eki');
    expect(planRow()).toHaveTextContent('1/5 taksit ödendi');
    expect(planRow()).toHaveTextContent('18 Ara ₺1.000,00 12 gün gecikti');
    expect(planRow()).toHaveTextContent('Kalan ₺7.000,00');
    expect(screen.getByTestId('plan-bar')).toHaveStyle({ width: `${(5000 / 12000) * 100}%` });
  });

  test('adresteki süzgeçle açılır; değişince ilk sayfaya döner ve adrese yazılır', async () => {
    ledgerApi.plans.mockResolvedValue(pageOf([ROW], { totalPages: 4 }));
    await show('?state=OVERDUE&branchId=2&page=2');
    expect(lastPlans()).toEqual({ state: 'OVERDUE', branchId: 2, page: 2 });
    expect(button('Gecikenler')).toHaveAttribute('aria-pressed', 'true');
    await press('Yaklaşanlar');
    expect(lastPlans()).toEqual({ state: 'DUE', branchId: 2, page: 0 });
    expect(address()).toBe('?state=DUE&branchId=2');
  });

  test('arama adrese yazılır', async () => {
    await show();
    await write('Ara', 'koltuk');
    await waitFor(() => expect(lastPlans()).toEqual({ state: 'OPEN', q: 'koltuk', page: 0 }));
    expect(address()).toBe('?q=koltuk');
  });

  // Geciken arama ?plan= bilgisini siliyor, yeni açılan pencere kendiliğinden kapanıyordu.
  test('arama yazılır yazılmaz açılan plan, arama uygulanınca kapanmaz', async () => {
    await show();
    await write('Ara', 'koltuk');
    await press('Ayşe Yılmaz, Köşe koltuk planını aç');
    expect(address()).toBe('?plan=70');
    await waitFor(() => expect(address()).toBe('?q=koltuk&plan=70'));
    expect(window_('Ayşe Yılmaz')).toBeInTheDocument();
  });

  // jsdom medya sorgusu uygulamaz; stil dosyasındaki kural metninden denetlenir.
  test('toplamlar geniş ekranda üç sütundur, telefonda not tutarın altına iner', async () => {
    await show();
    const totals = screen.getByRole('region', { name: 'Taksit toplamları' });
    expect(totals).toHaveClass('gunluk-sum', 'taksit-sum');
    expect(within(totals).getByText('8 açık planın kalanı')).toHaveClass('gunluk-sum-note');
    expect(within(totals).getByText('3 planda vadesi geçti')).toHaveClass('gunluk-sum-note');
    expect(STYLES).toMatch(
      /@media \(min-width: 761px\) \{\s*\.gunluk-sum\.taksit-sum \{\s*grid-template-columns: repeat\(3,/
    );
  });

  test('boş liste süzgece göre, hata sebebiyle görünür', async () => {
    ledgerApi.plans.mockResolvedValue(pageOf([]));
    await show('?state=OVERDUE');
    expect(screen.getByText('Geciken taksit yok')).toBeInTheDocument();
    ledgerApi.plans.mockRejectedValue(refused(500, 'X', 'Sunucu hatası.'));
    await press('Kapanan');
    expect(screen.getByText('Taksit planları yüklenemedi')).toBeInTheDocument();
    expect(screen.queryByText('Kapanan plan yok')).not.toBeInTheDocument();
  });

  test('yalnızca gören kişi tahsilat ve devreden taksit giremez', async () => {
    as({ admin: false, levels: { 1: 'VIEW' } });
    ledgerApi.setup.mockResolvedValue({ branches: [store(1, 'Merkez', 'VIEW')], banks: [], categories: [] });
    await show();
    expect(screen.queryByRole('button', { name: /Tahsil et/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Tahsilat ekle' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Devreden taksit ekle' })).not.toBeInTheDocument();
  });

  test('"Tahsil et" o planın penceresini açar, kayıttan sonra liste yenilenir', async () => {
    await show();
    await press('Tahsil et: Ayşe Yılmaz');
    expect(window_('Tahsilat ekle')).toHaveTextContent('Köşe koltuk');
    await write('Hangi kasa', '11');
    ledgerApi.plans.mockClear();
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith(
      expect.objectContaining({ planId: 70, amount: 1000, date: TODAY })
    );
    expect(ledgerApi.plans).toHaveBeenCalled();
  });
});

describe('tahsilatlar', () => {
  const PAID = entry(95, { planId: null, customerName: 'Murat Demir', amount: 5000 });
  const card = () => screen.getByRole('region', { name: 'Son tahsilatlar' });

  test('son tahsilatlar mağazaya göre istenir, planlı ve plansız ayrılır, tümüne gidilir', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([PAID, entry(90)], { totalElements: 12 }));
    await show('?branchId=1');
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Tahsilat');
    expect(ledgerApi.entries).toHaveBeenLastCalledWith({
      type: 'INSTALMENT_COLLECTION',
      branchId: 1,
      page: 0,
      size: 5,
    });
    const [first, second] = within(card()).getAllByRole('listitem');
    expect(first).toHaveTextContent('Murat Demir Tahsilat · Nakit, Ana Kasa');
    expect(second).toHaveTextContent('Ayşe Yılmaz Taksit · Nakit, Ana Kasa');
    expect(screen.getByRole('link', { name: '12 tahsilatın tümünü göster' })).toHaveAttribute(
      'href',
      '/gunluk/hareketler?type=INSTALMENT_COLLECTION&branchId=1'
    );
  });

  test('"Tahsilat ekle" planı olmayan ödemeyi kaydeder ve listeyi yeniler', async () => {
    await show('?branchId=1');
    expect(card()).toHaveTextContent('Henüz tahsilat yok');
    await press('Tahsilat ekle');
    await write('Tutar (₺)', '5000');
    await write('Müşteri adı soyadı', 'Murat Demir');
    ledgerApi.entries.mockClear();
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith(
      expect.objectContaining({ planId: null, amount: 5000, registerId: 11, customerName: 'Murat Demir' })
    );
    expect(ledgerApi.entries).toHaveBeenCalled();
  });

  test('okunamazsa sebebi yazar, taksit planları yine görünür', async () => {
    ledgerApi.entries.mockRejectedValue(refused(500, 'X', 'Sunucu hatası.'));
    await show();
    expect(card()).toHaveTextContent('Tahsilatlar yüklenemedi');
    expect(planRow()).toHaveTextContent('Köşe koltuk');
  });
});

describe('plan penceresi', () => {
  test('satırdan açılır, adreste durur, kapanınca adresten kalkar ve süzgeç korunur', async () => {
    await show('?state=OVERDUE');
    await press('Ayşe Yılmaz, Köşe koltuk planını aç');
    expect(address()).toBe('?state=OVERDUE&plan=70');
    expect(window_('Ayşe Yılmaz')).toBeInTheDocument();
    await press('Kapat');
    expect(address()).toBe('?state=OVERDUE');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  test('?plan ile doğrudan açılır; taksitlerin durumu ve kısmi ödeme yazar', async () => {
    await show('?plan=70');
    const lines = within(within(window_('Ayşe Yılmaz')).getByRole('list', { name: 'Taksitler' }))
      .getAllByRole('listitem')
      .map(({ textContent }) => textContent);
    expect(lines[0]).toMatch(/^Peşinat 10\.10\.2026 Ödendi/);
    expect(lines[2]).toMatch(
      /^2\. taksit 18\.12\.2026 Gecikti ₺2\.000,00₺1\.000,00 ödendi, ₺1\.000,00 kaldı/
    );
    expect(lines[3]).toMatch(/Bekliyor/);
  });

  test('görülmeyen mağazada alınan para sessizce eksik kalmaz', async () => {
    await show('?plan=70');
    expect(window_('Ayşe Yılmaz')).toHaveTextContent(
      '₺2.000,00, görme yetkiniz olmayan bir mağazada alındı.'
    );
  });

  test('WhatsApp bağlantısı yeni sekmede açılır, kendiliğinden gönderilmez', async () => {
    await show('?plan=70');
    const link = screen.getByRole('link', { name: /WhatsApp’tan hatırlat/ });
    expect(link).toHaveAttribute('href', expect.stringMatching(/^https:\/\/wa\.me\/905551234567\?text=/));
    expect(link).toHaveAttribute('target', '_blank');
    expect(link.rel).toContain('noopener');
    expect(window_('Ayşe Yılmaz')).toHaveTextContent('siz gönderirsiniz');
  });

  test('telefon yoksa WhatsApp bağlantısı çıkmaz', async () => {
    ledgerApi.plan.mockResolvedValue({ ...DETAIL, row: { ...ROW, customerPhone: null } });
    await show('?plan=70');
    expect(screen.queryByRole('link', { name: /WhatsApp/ })).not.toBeInTheDocument();
  });

  test('düğmeleri sunucunun verdiği yetki belirler', async () => {
    ledgerApi.plan.mockResolvedValue({ ...DETAIL, collectable: false, reschedulable: false });
    await show('?plan=70');
    expect(screen.queryByRole('button', { name: 'Tahsil et' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Vadeleri değiştir' })).not.toBeInTheDocument();
  });

  test('tahsilat üstte açılır; kayıttan sonra plana dönülür ve plan yenilenir', async () => {
    await show('?plan=70');
    await press('Tahsil et');
    await write('Hangi kasa', '11');
    ledgerApi.plan.mockClear();
    await press('Kaydet');
    expect(screen.queryByRole('dialog', { name: 'Tahsilat ekle' })).not.toBeInTheDocument();
    expect(window_('Ayşe Yılmaz')).toBeInTheDocument();
    expect(ledgerApi.plan).toHaveBeenCalledWith(70);
  });

  test('tahsilat satırı düzeltme penceresini açar', async () => {
    await show('?plan=70');
    await press(/01\.12\.2026 Nakit, Ana Kasa/);
    expect(window_('Tahsilatı düzelt')).toBeInTheDocument();
    expect(screen.getByLabelText('Tutar (₺)')).toHaveValue('3.000,00');
  });

  test('telefonda tahsilat satırı iki sütuna iner', () => {
    expect(STYLES).toMatch(
      /@media \(max-width: 480px\) \{\s*\.gunluk-row\.taksit-collection \{\s*grid-template-columns: minmax\(0, 1fr\) auto;/
    );
  });

  test('iptal edilmiş plan hata değil, açıklamadır', async () => {
    ledgerApi.plan.mockRejectedValue(refused(404, 'RESOURCE_001', 'Bulunamadı.'));
    await show('?plan=70');
    expect(window_('Taksit planı')).toHaveTextContent('Bu plan silinmiş ya da artık görme yetkiniz yok.');
  });
});

describe('vade değiştirme', () => {
  const open = async () => {
    await show('?plan=70');
    await press('Vadeleri değiştir');
  };
  const sent = () => ledgerApi.reschedulePlan.mock.calls.at(-1);

  test('vade değişince sonrakiler kayar; peşinat dışında bütün plan sürümüyle gönderilir', async () => {
    await open();
    expect(screen.queryByLabelText('1. vade')).not.toBeInTheDocument();
    await write('2. vade', '2027-01-05');
    await press('Kaydet');
    expect(sent()).toEqual([
      70,
      {
        version: 4,
        instalments: [
          { dueDate: '2026-11-18', amount: 2000 },
          { dueDate: '2027-01-05', amount: 2000 },
          { dueDate: '2027-02-05', amount: 2000 },
          { dueDate: '2027-03-05', amount: 2000 },
          { dueDate: '2027-04-05', amount: 2000 },
        ],
      },
    ]);
    expect(screen.queryByRole('dialog', { name: 'Vadeleri değiştir' })).not.toBeInTheDocument();
  });

  test('kaydırma kapalıysa öteki vadeler kalır', async () => {
    await open();
    fireEvent.click(screen.getByRole('checkbox', { name: /sonraki vadeleri de kaydır/ }));
    await write('2. vade', '2027-01-05');
    expect(screen.getByLabelText('3. vade')).toHaveValue('2027-01-18');
  });

  test('toplam tutmadıkça gönderilmez, fark anında yazar', async () => {
    await open();
    await write('5. tutar (₺)', '1500');
    expect(window_('Vadeleri değiştir')).toHaveTextContent('₺10.000,00 olmalı, ₺500,00 eksik.');
    await press('Kaydet');
    expect(ledgerApi.reschedulePlan).not.toHaveBeenCalled();
    await write('4. tutar (₺)', '2500');
    expect(window_('Vadeleri değiştir')).toHaveTextContent('Toplam tutuyor.');
    await press('Kaydet');
    expect(ledgerApi.reschedulePlan).toHaveBeenCalledTimes(1);
  });

  // Peşinat, planın satış günündeki satırıdır; aynı güne ikinci vade yazılamaz.
  test('taksit peşinatın alındığı güne çekilemez', async () => {
    const instalments = [
      line(0, '2026-10-10', 2000, 2000, 'PAID'),
      line(1, '2026-12-18', 10000, 0, 'OVERDUE'),
    ];
    ledgerApi.plan.mockResolvedValue({ ...DETAIL, instalments });
    await open();
    await write('1. vade', '2026-10-10');
    await press('Kaydet');
    expect(ledgerApi.reschedulePlan).not.toHaveBeenCalled();
    await write('1. vade', '2026-10-11');
    await press('Kaydet');
    expect(ledgerApi.reschedulePlan).toHaveBeenCalledTimes(1);
  });

  describe('peşinatın bir kısmı alınmamışsa', () => {
    const openWith = async (paid) => {
      const instalments = [
        line(0, '2026-10-10', 2000, paid, 'OVERDUE'),
        line(1, '2027-01-18', 5000, 0, 'WAITING'),
        line(2, '2027-02-18', 5000, 0, 'WAITING'),
      ];
      ledgerApi.plan.mockResolvedValue({ ...DETAIL, instalments });
      await open();
    };

    test.each([
      [1500, '₺500,00', '₺10.500,00', 5500],
      [0, '₺2.000,00', '₺12.000,00', 7000],
    ])('%s alınmışsa eksiği taksitlere dağıtılır', async (paid, missing, total, last) => {
      await openWith(paid);
      expect(window_('Vadeleri değiştir')).toHaveTextContent(`Peşinatın ${missing} kadarı alınmadı`);
      expect(window_('Vadeleri değiştir')).toHaveTextContent(`${total} olmalı, ${missing} eksik.`);
      await press('Kaydet');
      expect(ledgerApi.reschedulePlan).not.toHaveBeenCalled();
      await press(`Eksik ${missing} tutarı son taksite ekle`);
      expect(screen.getByText(/^Peşinatın/)).toHaveFocus();
      expect(screen.queryByRole('button', { name: /son taksite ekle/ })).not.toBeInTheDocument();
      await press('Kaydet');
      expect(sent()[1].instalments).toEqual([
        { dueDate: '2027-01-18', amount: 5000 },
        { dueDate: '2027-02-18', amount: last },
      ]);
    });

    // Peşinat tahsilatı siz bakarken düzeltilir: plan sürümü değişmez, gereken toplam değişir.
    test('sunucu yeni toplamı isterse pencere onu öğrenir, yazılan vade kalır', async () => {
      await openWith(2000);
      await write('2. vade', '2027-03-01');
      const lowered = [
        line(0, '2026-10-10', 2000, 1500, 'OVERDUE'),
        line(1, '2027-01-18', 5000, 0, 'WAITING'),
        line(2, '2027-02-18', 5000, 0, 'WAITING'),
      ];
      ledgerApi.plan.mockResolvedValue({ ...DETAIL, instalments: lowered });
      ledgerApi.reschedulePlan.mockRejectedValueOnce(refused(400, 'VAL_002', 'Toplam ₺10.500,00 olmalı.'));
      await press('Kaydet');
      expect(screen.getByLabelText('2. vade')).toHaveValue('2027-03-01');
      await press('Eksik ₺500,00 tutarı son taksite ekle');
      await press('Kaydet');
      expect(sent()[1].instalments).toEqual([
        { dueDate: '2027-01-18', amount: 5000 },
        { dueDate: '2027-03-01', amount: 5500 },
      ]);
    });

    test('tamamı alınmışsa açıklama ve düğme çıkmaz', async () => {
      await openWith(2000);
      expect(window_('Vadeleri değiştir')).not.toHaveTextContent('Peşinatın');
      expect(window_('Vadeleri değiştir')).toHaveTextContent('Toplam tutuyor.');
    });
  });

  test('plan bu arada değiştiyse güncel hâli yüklenir ve yeniden onay beklenir', async () => {
    await open();
    await write('2. vade', '2027-01-05');
    ledgerApi.reschedulePlan.mockRejectedValueOnce(refused(409, 'LEDGER_004', 'Yenileyin.'));
    ledgerApi.plan.mockResolvedValue({ ...DETAIL, entry: { ...DETAIL.entry, version: 5 } });
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Güncel hâli yüklendi, kontrol edip yeniden kaydedin.'
    );
    expect(screen.getByLabelText('2. vade')).toHaveValue('2026-12-18');
    await press('Kaydet');
    expect(sent()[1].version).toBe(5);
  });

  test('yanıtı kaybolup kaydedilmiş değişiklik, yeniden denenince tamamlanmış sayılır', async () => {
    await open();
    await write('5. vade', '2027-03-25');
    ledgerApi.reschedulePlan
      .mockRejectedValueOnce(new Error('Network Error'))
      .mockRejectedValueOnce(refused(409, 'LEDGER_004', 'Yenileyin.'));
    await press('Kaydet');
    const instalments = DETAIL.instalments.map((row) =>
      row.seq === 5 ? { ...row, dueDate: '2027-03-25' } : row
    );
    ledgerApi.plan.mockResolvedValue({ ...DETAIL, instalments });
    await press('Kaydet');
    expect(screen.getByText('Vadeler değiştirildi.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'Vadeleri değiştir' })).not.toBeInTheDocument();
  });
});

describe('devreden taksit', () => {
  const open = async () => {
    await show('?branchId=1');
    await press('Devreden taksit ekle');
  };

  test('satış sayılmadığı yazar; plan tutar, sayı ve ilk vadeden doğar', async () => {
    await open();
    expect(window_('Devreden taksit ekle')).toHaveTextContent('Satış sayılmaz');
    await write('Tutar (₺)', '1000');
    await write('Müşteri adı soyadı', 'Mehmet Kaya');
    await write('Kalan taksit sayısı', '3');
    await write('İlk vade', '2026-11-30');
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith({
      requestId: expect.any(String),
      type: 'OPENING_INSTALMENT',
      amount: 1000,
      date: TODAY,
      registerId: 11,
      description: null,
      customerName: 'Mehmet Kaya',
      customerPhone: null,
      instalments: [
        { dueDate: '2026-11-30', amount: 333.33 },
        { dueDate: '2026-12-30', amount: 333.33 },
        { dueDate: '2027-01-30', amount: 333.34 },
      ],
    });
  });

  test('ad ve taksit sayısı olmadan, 60’tan çok taksitle kaydedilmez', async () => {
    await open();
    await write('Tutar (₺)', '1000');
    await write('Kalan taksit sayısı', '61');
    await press('Kaydet');
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
    expect(window_('Devreden taksit ekle')).toHaveTextContent('Müşterinin adını soyadını yazın.');
    expect(window_('Devreden taksit ekle')).toHaveTextContent('1 ile 60 arasında');
  });

  test('elle bozulan plan toplamı gönderilmez; tutar değişince plan yeniden hesaplanır', async () => {
    await open();
    await write('Tutar (₺)', '1000');
    await write('Müşteri adı soyadı', 'Mehmet Kaya');
    await write('Kalan taksit sayısı', '2');
    await press('Planı gör ve düzenle');
    await write('1. tutar (₺)', '400');
    await press('Kaydet');
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
    expect(window_('Devreden taksit ekle')).toHaveTextContent('₺1.000,00 olmalı, ₺100,00 eksik.');
    await write('Tutar (₺)', '900');
    await press('Kaydet');
    expect(ledgerApi.createEntry.mock.calls[0][0].instalments.map(({ amount }) => amount)).toEqual([
      450, 450,
    ]);
  });

  test('kaydetmenin açtığı plan, hata yazarken çözülünce kapanmaz', async () => {
    await open();
    await write('Tutar (₺)', '6000');
    await write('Müşteri adı soyadı', 'Mehmet Kaya');
    await write('Kalan taksit sayısı', '2');
    await press('Planı gör ve düzenle');
    await write('1. tutar (₺)', '2000');
    await press('Planı gizle');
    expect(screen.getByText('Taksitlerin toplamı ₺6.000,00 olmalı, ₺1.000,00 eksik.')).toBeInTheDocument();
    await press('Kaydet');
    act(() => screen.getByLabelText('1. tutar (₺)').focus());
    await write('1. tutar (₺)', '3000');
    expect(screen.getByLabelText('1. tutar (₺)')).toHaveFocus();
  });

  test('kayıtlı olanın tutarı değişmez, planı gönderilmez', async () => {
    const saved = entry(70, { type: 'OPENING_INSTALMENT', method: null, amount: 7000, version: 6 });
    ledgerApi.plan.mockResolvedValue({
      ...DETAIL,
      entry: saved,
      row: { ...ROW, type: 'OPENING_INSTALMENT' },
    });
    ledgerApi.updateEntry.mockResolvedValue(saved);
    await show('?plan=70');
    await press('Devreden taksit kaydını aç');
    expect(screen.getByLabelText('Tutar (₺)')).toBeDisabled();
    await write('Müşteri adı soyadı', 'Ayşe Y.');
    await press('Kaydet');
    const [id, body] = ledgerApi.updateEntry.mock.calls[0];
    expect(id).toBe(70);
    expect(body).toMatchObject({ customerName: 'Ayşe Y.', amount: 7000, version: 6 });
    expect(body).not.toHaveProperty('instalments');
  });
});
