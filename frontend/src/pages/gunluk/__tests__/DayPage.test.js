import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import '../DayPage'; // lazy sayfanın ilk derlenmesi ilk testin bekleme süresine girmesin
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));
jest.mock('../SetupPage', () => ({ __esModule: true, default: () => null }));

const TODAY = '2026-12-28';
const register = (id, name) => ({ id, name, openingDate: '2026-12-01', active: true });
const MERKEZ = {
  id: 1,
  name: 'Merkez',
  active: true,
  level: 'MANAGE',
  registers: [register(11, 'Ana Kasa')],
};
const CARSI = {
  id: 2,
  name: 'Çarşı',
  active: true,
  level: 'MANAGE',
  registers: [register(21, 'Şube Kasası')],
};
const withLevel = (level) => [
  { ...MERKEZ, level },
  { ...CARSI, level },
];
const entry = (id, type, extra) => ({
  id,
  type,
  method: null,
  date: TODAY,
  createdAt: `${TODAY}T10:12:30.5`,
  amount: 100,
  branchName: 'Merkez',
  registerId: 11,
  registerName: 'Ana Kasa',
  counterRegisterId: null,
  counterRegisterName: null,
  bankId: null,
  bankName: null,
  categoryId: null,
  categoryName: null,
  description: null,
  settled: false,
  commission: 0,
  refundDeducted: 0,
  createdBy: 'ayse',
  editable: true,
  lockReason: null,
  version: 0,
  ...extra,
});
const ZIRAAT = { bankId: 5, bankName: 'Ziraat Bankası' };
const DAY = {
  date: TODAY,
  totals: {
    sales: 18100,
    cashSales: 3200,
    cardSales: 14900,
    transferSales: 0,
    expenses: 1132,
    commission: 492,
    net: 16968,
    settled: 24108,
  },
  income: [
    entry(1, 'SALE', { method: 'CARD', ...ZIRAAT, amount: 14900, description: 'Köşe koltuk' }),
    entry(2, 'SALE', { method: 'CASH', amount: 3200 }),
  ],
  expenses: [entry(3, 'EXPENSE', { method: 'CASH', amount: 640, categoryId: 8, categoryName: 'Yemek' })],
  transfers: [
    entry(4, 'BANK_SETTLEMENT', {
      ...ZIRAAT,
      registerId: null,
      registerName: null,
      amount: 24108,
      commission: 492,
    }),
    entry(5, 'BANK_DEPOSIT', { ...ZIRAAT, amount: 5000 }),
    entry(6, 'CASH_IN', { amount: 300, description: 'Para üstü' }),
    entry(7, 'REGISTER_TRANSFER', { amount: 50, counterRegisterId: 21, counterRegisterName: 'Şube Kasası' }),
    entry(8, 'COUNT_SHORTAGE', {
      amount: 20,
      editable: false,
      lockReason: 'Bu kasanın günü kapalı. Önce günü yeniden açın.',
    }),
  ],
  registers: [
    {
      registerId: 11,
      registerName: 'Ana Kasa',
      branchName: 'Merkez',
      balance: 7960,
      closing: null,
      closable: true,
      locked: false,
    },
    {
      registerId: 21,
      registerName: 'Şube Kasası',
      branchName: 'Çarşı',
      balance: 2500,
      closing: null,
      closable: false,
      locked: false,
    },
  ],
};
const EMPTY = {
  ...DAY,
  totals: {
    sales: 0,
    cashSales: 0,
    cardSales: 0,
    transferSales: 0,
    expenses: 0,
    commission: 0,
    net: 0,
    settled: 0,
  },
  income: [],
  expenses: [],
  transfers: [],
};

const as = (me) =>
  ledgerApi.me.mockResolvedValue({
    admin: false,
    hasAccess: true,
    levels: { 1: 'MANAGE' },
    today: TODAY,
    ...me,
  });
const setupOf = (branches) =>
  ledgerApi.setup.mockResolvedValue({
    branches,
    banks: [{ id: 5, name: 'Ziraat Bankası', active: true }],
    categories: [{ id: 8, name: 'Yemek', active: true }],
  });
const Address = () => <p data-testid="address">{useLocation().pathname}</p>;
const show = async () => {
  render(
    <MemoryRouter initialEntries={['/gunluk']}>
      <AdminToastProvider>
        <GunlukLayout />
      </AdminToastProvider>
      <Address />
    </MemoryRouter>
  );
  // Yüklü makinede lazy sayfanın ilk çizimi varsayılan 1 saniyeyi aşabiliyor.
  await screen.findByRole('heading', { level: 1 }, { timeout: 4000 });
  await waitFor(() => expect(screen.queryByText(/^(Yükleniyor|Yenileniyor)…$/)).not.toBeInTheDocument());
};
const heading = () => screen.getByRole('heading', { level: 1 }).textContent;
const button = (name) => screen.getByRole('button', { name });
const noButton = (name) => expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
const press = (name) => act(async () => void fireEvent.click(button(name)));
const region = (name) => screen.getByRole('region', { name });
const line = (section, text) =>
  within(section)
    .getAllByRole('listitem')
    .find((item) => item.textContent.includes(text));
const write = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const focusPage = () => act(async () => void window.dispatchEvent(new Event('focus')));
const later = () => {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, answer: (value) => act(async () => resolve(value)) };
};
const MERKEZ_ROW = 'Merkez, Ana Kasa';

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  [
    'me',
    'setup',
    'day',
    'createEntry',
    'updateEntry',
    'cancelEntry',
    'closeDay',
    'reopenDay',
    'entryHistory',
  ].forEach((name) => jest.spyOn(ledgerApi, name).mockResolvedValue([]));
  as();
  setupOf([MERKEZ, CARSI]);
  ledgerApi.day.mockResolvedValue(DAY);
});

describe('günün görünümü', () => {
  test('toplamlar sunucudan gelir, dağılım yazıyla da okunur', async () => {
    await show();
    expect(heading()).toBe('28 Aralık Pazartesi');
    expect(ledgerApi.day).toHaveBeenCalledWith({ date: TODAY });
    const summary = region('Günün özeti');
    ['Satış₺18.100,00', 'Gider₺1.132,00', 'Günün farkı₺16.968,00'].forEach((text) =>
      expect(summary).toHaveTextContent(text)
    );
    ['Nakit ₺3.200,00', 'Kredi kartı ₺14.900,00', 'Havale ₺0,00'].forEach((text) =>
      expect(summary).toHaveTextContent(text)
    );
  });

  test('banka kesintisi gider sütununda satırdır, tıklanmaz ve kayıt sayılmaz', async () => {
    await show();
    const expenses = region('Gider');
    expect(expenses).toHaveTextContent('1 kayıt');
    expect(expenses).toHaveTextContent('₺1.132,00');
    expect(line(expenses, 'Banka kesintisi')).toHaveTextContent('₺492,00');
    expect(within(expenses).getAllByRole('button')).toHaveLength(1);
  });

  test('satışsız günde sıfırlar ve boş metinler görünür, bölme hatası olmaz', async () => {
    ledgerApi.day.mockResolvedValue(EMPTY);
    await show();
    expect(region('Günün özeti')).toHaveTextContent('Nakit ₺0,00');
    expect(screen.queryByTestId('split-bar')).not.toBeInTheDocument();
    expect(region('Gelir')).toHaveTextContent('Bu gün için satış girilmemiş. “Satış ekle” ile başlayın.');
    expect(region('Gider')).toHaveTextContent('Bu gün için gider girilmemiş.');
    expect(screen.queryByText('Banka kesintisi')).not.toBeInTheDocument();
    expect(region('Bankaya yatanlar')).toHaveTextContent('Bu gün bankaya yatan yok.');
    expect(screen.queryByRole('region', { name: 'Kasa hareketleri' })).not.toBeInTheDocument();
  });

  test('ilk yükleme hatası boş gün sanılmaz, yeniden denenir', async () => {
    ledgerApi.day.mockRejectedValueOnce(new Error('Network Error'));
    await show();
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(screen.queryByRole('region', { name: 'Gelir' })).not.toBeInTheDocument();
    await press(/Tekrar Dene/);
    expect(region('Gelir')).toHaveTextContent('Köşe koltuk');
  });

  test('tek mağaza varsa mağaza seçimi sorulmaz', async () => {
    setupOf([MERKEZ]);
    await show();
    expect(screen.queryByLabelText('Mağaza')).not.toBeInTheDocument();
  });

  test('mağaza seçilince gün o mağaza için istenir, eksik kalan rakamlar söylenir', async () => {
    await show();
    expect(screen.queryByText(/Banka kesintisi mağazalara bölünmez/)).not.toBeInTheDocument();
    await act(async () => write('Mağaza', '2'));
    expect(ledgerApi.day).toHaveBeenLastCalledWith({ date: TODAY, branchId: 2 });
    expect(region('Gider')).toHaveTextContent(
      'Banka kesintisi mağazalara bölünmez, yalnızca “Tüm mağazalar” görünümünde yer alır.'
    );
    expect(region('Bankaya yatanlar')).toHaveTextContent(
      'Bankaların ödemeleri “Tüm mağazalar” görünümündedir.'
    );
  });
});

describe('gün değiştirme', () => {
  test('önceki güne gidilir, bugüne dönülür, yarına geçilmez', async () => {
    await show();
    expect(button('Sonraki gün')).toBeDisabled();
    noButton('Bugüne dön');
    await press('Önceki gün');
    expect(heading()).toBe('27 Aralık Pazar');
    expect(ledgerApi.day).toHaveBeenLastCalledWith({ date: '2026-12-27' });
    await press('Bugüne dön');
    expect(heading()).toBe('28 Aralık Pazartesi');
  });

  test('yeni gün gelene kadar eski rakamlar durur ama kullanılamaz; geç gelen eski yanıt yazılmaz', async () => {
    await show();
    const [slow, fast] = [later(), later()];
    ledgerApi.day.mockReturnValueOnce(slow.promise).mockReturnValueOnce(fast.promise);
    await press('Önceki gün');
    expect(screen.getByText('Yenileniyor…')).toBeInTheDocument();
    expect(region('Günün özeti')).toHaveTextContent('₺18.100,00');
    expect(screen.getByTestId('day-body')).toHaveAttribute('inert');
    await press('Önceki gün');
    await fast.answer({ ...EMPTY, date: '2026-12-26' });
    expect(region('Günün özeti')).toHaveTextContent('Satış₺0,00');
    expect(screen.getByTestId('day-body')).not.toHaveAttribute('inert');
    await slow.answer(DAY);
    expect(region('Günün özeti')).toHaveTextContent('Satış₺0,00');
    expect(screen.queryByText('Yenileniyor…')).not.toBeInTheDocument();
  });

  // Başka günün rakamı yeni başlığın altında kalmamalı.
  test('yeni gün yüklenemezse eski günün rakamları kaldırılır', async () => {
    await show();
    ledgerApi.day.mockRejectedValueOnce(new Error('Network Error'));
    await press('Önceki gün');
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(screen.queryByText('₺18.100,00')).not.toBeInTheDocument();
  });

  test('gece yarısından sonra odaklanınca yeni güne geçer ve söyler', async () => {
    await show();
    as({ today: '2026-12-29' });
    await focusPage();
    expect(heading()).toBe('29 Aralık Salı');
    expect(screen.getByText('Gün değişti, 29 Aralık Salı gösteriliyor.')).toBeInTheDocument();
    expect(ledgerApi.day).toHaveBeenLastCalledWith({ date: '2026-12-29' });
  });

  test('bilerek açılmış geçmiş gün, bugün değişince yerinde kalır', async () => {
    await show();
    await press('Önceki gün');
    as({ today: '2026-12-29' });
    await focusPage();
    expect(heading()).toBe('27 Aralık Pazar');
    expect(screen.queryByText(/Gün değişti/)).not.toBeInTheDocument();
  });

  test('yeni kayıt penceresi açılmadan önce sunucunun günü sorulur', async () => {
    await show();
    as({ today: '2026-12-29' });
    await press('Satış ekle');
    expect(screen.getByLabelText('Tarih')).toHaveValue('2026-12-29');
  });

  test('açık pencerenin tarihi gün değişince değişmez', async () => {
    await show();
    await press('Satış ekle');
    write('Tutar (₺)', '75');
    as({ today: '2026-12-29' });
    await focusPage();
    expect(heading()).toBe('29 Aralık Salı');
    expect(screen.getByLabelText('Tarih')).toHaveValue(TODAY);
    expect(screen.getByLabelText('Tutar (₺)')).toHaveValue('75');
  });
});

describe('kayıttan sonra', () => {
  test('yalnızca gün verisi tazelenir', async () => {
    await show();
    await press('Satış ekle');
    write('Tutar (₺)', '100');
    write('Mağaza ve kasa', '11');
    [ledgerApi.me, ledgerApi.setup, ledgerApi.day].forEach((call) => call.mockClear());
    ledgerApi.day.mockResolvedValue({ ...DAY, totals: { ...DAY.totals, sales: 18200 } });
    await press('Kaydet');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(region('Günün özeti')).toHaveTextContent('Satış₺18.200,00');
    expect(ledgerApi.day).toHaveBeenCalledTimes(1);
    expect(ledgerApi.me).not.toHaveBeenCalled();
    expect(ledgerApi.setup).not.toHaveBeenCalled();
  });

  test('tazelenemezse eski rakamlar durur ve güncel olmadığı söylenir', async () => {
    await show();
    await press('Satış ekle');
    write('Tutar (₺)', '100');
    write('Mağaza ve kasa', '11');
    ledgerApi.day.mockRejectedValueOnce(new Error('Network Error'));
    await press('Kaydet');
    expect(region('Günün özeti')).toHaveTextContent('₺18.100,00');
    expect(screen.getByText(/Rakamlar yenilenemedi, güncel olmayabilir/)).toBeInTheDocument();
    await press('Yeniden dene');
    expect(screen.queryByText(/Rakamlar yenilenemedi/)).not.toBeInTheDocument();
  });

  test('sürüm çakışmasında arkadaki gün yenilenirken pencere sökülmez', async () => {
    await show();
    await press(/Köşe koltuk/);
    const dialog = screen.getByRole('dialog');
    ledgerApi.updateEntry.mockRejectedValueOnce(
      Object.assign(new Error('x'), {
        response: { status: 409, data: { errorCode: 'LEDGER_004', message: 'x' } },
      })
    );
    const fresh = { ...DAY.income[0], amount: 15000, version: 1 };
    ledgerApi.day.mockResolvedValue({ ...DAY, income: [fresh] });
    await press('Kaydet');
    expect(screen.getByRole('dialog')).toBe(dialog);
    expect(screen.getByLabelText('Tutar (₺)')).toHaveValue('15.000,00');
    await waitFor(() => expect(screen.queryByText('Geçmiş yükleniyor…')).not.toBeInTheDocument());
  });
});

describe('kim ne yapabilir', () => {
  const ACTIONS = [
    'Satış ekle',
    'Gider ekle',
    `Para koy: ${MERKEZ_ROW}`,
    `Para al: ${MERKEZ_ROW}`,
    `Aktar: ${MERKEZ_ROW}`,
    `Bankaya yatır: ${MERKEZ_ROW}`,
  ];

  test('yalnızca gören kişiye ekleme düğmesi çıkmaz, kayıtları açabilir', async () => {
    setupOf(withLevel('VIEW'));
    ledgerApi.day.mockResolvedValue({
      ...DAY,
      registers: DAY.registers.map((line) => ({ ...line, closable: false })),
    });
    await show();
    [...ACTIONS, `Say ve kapat: ${MERKEZ_ROW}`, 'Kasadan bankaya yatır'].forEach(noButton);
    expect(button(/Köşe koltuk/)).toBeEnabled();
  });

  test('kayıt giren bugün ekler, geçmiş günde ekleyemez ve sebebini okur', async () => {
    setupOf(withLevel('RECORD'));
    await show();
    ACTIONS.forEach((name) => expect(button(name)).toBeInTheDocument());
    await press('Önceki gün');
    ACTIONS.forEach(noButton);
    expect(screen.getByText('Geçmiş güne yalnızca mağazayı yöneten kişi kayıt ekler.')).toBeInTheDocument();
  });

  test('yöneten geçmiş güne de ekler, pencere o günle açılır', async () => {
    await show();
    await press('Önceki gün');
    await press('Gider ekle');
    expect(screen.getByRole('dialog', { name: 'Gider ekle' })).toBeInTheDocument();
    expect(screen.getByLabelText('Tarih')).toHaveValue('2026-12-27');
  });

  test('yönetici mağaza seviyesine bakılmadan ekler', async () => {
    as({ admin: true });
    setupOf(withLevel(null));
    await show();
    ACTIONS.forEach((name) => expect(button(name)).toBeInTheDocument());
  });

  test('yazılabilen ikinci kasa yoksa "Aktar" çıkmaz', async () => {
    setupOf([MERKEZ, { ...CARSI, level: 'VIEW' }]);
    await show();
    noButton(`Aktar: ${MERKEZ_ROW}`);
    expect(button(`Para koy: ${MERKEZ_ROW}`)).toBeInTheDocument();
  });

  test('düğmeye art arda basmak tek pencere açar', async () => {
    await show();
    const answer = later();
    ledgerApi.me.mockReturnValue(answer.promise);
    ledgerApi.me.mockClear();
    fireEvent.click(button('Satış ekle'));
    fireEvent.click(button('Satış ekle'));
    await answer.answer({ admin: true, hasAccess: true, levels: {}, today: TODAY });
    expect(ledgerApi.me).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
  });

  test('beklerken açılan başka kaydın değerleri yeni kayda taşınmaz', async () => {
    await show();
    const answer = later();
    ledgerApi.me.mockReturnValue(answer.promise);
    fireEvent.click(button('Satış ekle'));
    await press(/Köşe koltuk/);
    expect(screen.getByLabelText('Tutar (₺)')).toHaveValue('14.900,00');
    await answer.answer({ admin: true, hasAccess: true, levels: {}, today: TODAY });
    expect(screen.getByRole('dialog', { name: 'Satış ekle' })).toBeInTheDocument();
    expect(screen.getByLabelText('Tutar (₺)')).toHaveValue('');
  });

  test('yetki bu arada kalktıysa pencere açılmaz, sebebi söylenir', async () => {
    await show();
    setupOf(withLevel('VIEW'));
    await press('Satış ekle');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByText('Bu güne kayıt ekleyebileceğiniz bir kasa kalmadı.')).toBeInTheDocument();
  });

  test('hiç kasa yokken yöneten kişi kurulum ekranına yönlendirilir', async () => {
    setupOf([{ ...MERKEZ, registers: [] }]);
    await show();
    expect(ledgerApi.day).not.toHaveBeenCalled();
    noButton('Satış ekle');
    await press('Mağazalar ve yetkiler');
    expect(screen.getByTestId('address')).toHaveTextContent('/gunluk/magazalar');
  });

  test('hiç kasa yokken kayıt giren yöneticisine yönlendirilir', async () => {
    as({ levels: { 1: 'RECORD' } });
    setupOf([{ ...MERKEZ, level: 'RECORD', registers: [] }]);
    await show();
    expect(
      screen.getByText('Kayıt girmek için bir kasa gerekir. Yöneticinizden eklemesini isteyin.')
    ).toBeInTheDocument();
    noButton('Mağazalar ve yetkiler');
  });
});

describe('kasalar', () => {
  const closing = {
    id: 70,
    registerId: 11,
    date: TODAY,
    expected: 1000,
    counted: 950,
    difference: -50,
    reopenable: true,
  };
  const withRegister = (extra) =>
    ledgerApi.day.mockResolvedValue({ ...DAY, registers: [{ ...DAY.registers[0], ...extra }] });
  const CASH_ACTIONS = ['Para koy', 'Para al', 'Aktar', 'Bankaya yatır', 'Say ve kapat'].map(
    (action) => `${action}: ${MERKEZ_ROW}`
  );

  test('açık kasada olması gereken nakit ve sayım penceresi', async () => {
    await show();
    expect(region('Kasalar')).toHaveTextContent('₺7.960,00');
    await press(`Say ve kapat: ${MERKEZ_ROW}`);
    expect(screen.getByRole('dialog', { name: 'Ana Kasa, gün sonu' })).toHaveTextContent('₺7.960,00');
  });

  test('kapanmış kasada bakiye değil kapanışın beklenen, sayılan ve farkı görünür', async () => {
    withRegister({ balance: 950, closing, closable: false, locked: true });
    await show();
    const text = region('Kasalar').textContent;
    expect(text).toContain('Olması gereken ₺1.000,00');
    expect(text).toContain('Sayılan ₺950,00');
    expect(text).toContain('Kapandı, ₺50,00 eksik');
    CASH_ACTIONS.forEach(noButton);
    await press(`Günü aç: ${MERKEZ_ROW}`);
    expect(screen.getByRole('dialog', { name: 'Ana Kasa, günü aç' })).toBeInTheDocument();
  });

  test('farksız kapanış ve açma yetkisi olmayan kişi', async () => {
    withRegister({
      closing: { ...closing, counted: 1000, difference: 0, reopenable: false },
      closable: false,
      locked: true,
    });
    await show();
    expect(region('Kasalar')).toHaveTextContent('Kapandı, tam');
    noButton(`Günü aç: ${MERKEZ_ROW}`);
  });

  test('sonraki bir kapanışla kilitlenen gün "Gün kapalı" yazar, işlem sunmaz', async () => {
    withRegister({ closing: null, closable: false, locked: true });
    await show();
    expect(region('Kasalar')).toHaveTextContent('Gün kapalı');
    [...CASH_ACTIONS, `Günü aç: ${MERKEZ_ROW}`].forEach(noButton);
  });

  test('yazılabilen bütün kasalar kapandıysa ekleme düğmeleri kalkar, sebebi yazılır', async () => {
    setupOf([MERKEZ]);
    withRegister({ closing, closable: false, locked: true });
    await show();
    ['Satış ekle', 'Gider ekle', 'Kasadan bankaya yatır'].forEach(noButton);
    expect(
      screen.getByText('Bu günün kasaları kapandı. Kayıt eklemek için önce günü açmak gerekir.')
    ).toBeInTheDocument();
  });

  test('kapanmış günden geçerken onun kilidi yeni güne uygulanmaz', async () => {
    setupOf([MERKEZ]);
    withRegister({ closing, closable: false, locked: true });
    await show();
    ledgerApi.day.mockReturnValue(new Promise(() => {}));
    await press('Önceki gün');
    expect(button('Satış ekle')).toBeInTheDocument();
    expect(screen.queryByText(/kasaları kapandı/)).not.toBeInTheDocument();
  });

  test('satırdaki işlem kendi kasasıyla açılır', async () => {
    await show();
    await press('Para koy: Çarşı, Şube Kasası');
    expect(screen.getByRole('dialog', { name: 'Kasaya para koy' })).toBeInTheDocument();
    expect(screen.getByLabelText('Hangi kasaya')).toHaveValue('21');
  });
});

describe('satırlar', () => {
  test('kart satışının durumu ve ödeme şekli yazar', async () => {
    ledgerApi.day.mockResolvedValue({
      ...DAY,
      income: [DAY.income[0], { ...DAY.income[0], id: 9, settled: true }],
    });
    await show();
    const [waiting, settled] = within(region('Gelir')).getAllByRole('button');
    expect(waiting).toHaveTextContent(
      '10:12 Köşe koltuk Kredi kartı, Ziraat Bankası Bankada bekliyor ₺14.900,00'
    );
    expect(settled).toHaveTextContent('Yattı');
  });

  test('sonradan girilen kaydın giriş saati günün saati gibi gösterilmez', async () => {
    ledgerApi.day.mockResolvedValue({ ...DAY, income: [{ ...DAY.income[0], date: '2026-12-20' }] });
    await show();
    expect(region('Gelir')).not.toHaveTextContent('10:12');
  });

  test.each([
    [/Köşe koltuk/, 'Satışı düzelt'],
    [/Yemek/, 'Gideri düzelt'],
    [/Ana Kasa → Ziraat Bankası/, 'Bankaya yatırmayı düzelt'],
    [/Para üstü/, 'Para koymayı düzelt'],
    [/Ana Kasa → Şube Kasası/, 'Aktarımı düzelt'],
    [/Kasa farkı/, 'Kasa farkı'],
  ])('%s satırı kendi penceresini açar', async (row, title) => {
    await show();
    await press(row);
    expect(screen.getByRole('dialog', { name: title })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText('Geçmiş yükleniyor…')).not.toBeInTheDocument());
  });

  test('kasa farkı salt okunurdur ve sebebini söyler', async () => {
    await show();
    await press(/Kasa farkı/);
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveTextContent('Bu kasanın günü kapalı. Önce günü yeniden açın.');
    expect(dialog).toHaveTextContent('₺20,00 eksik');
    expect(
      within(dialog)
        .getAllByRole('button')
        .map((b) => b.textContent)
    ).toEqual(['Kapat']);
  });

  test('banka ödemesi satırı henüz tıklanmaz, kesintisini yazar', async () => {
    await show();
    const row = line(region('Bankaya yatanlar'), 'Ziraat Bankası kart ödemesi');
    expect(row).toHaveTextContent('₺24.108,00');
    expect(row).toHaveTextContent('Banka kesintisi ₺492,00');
    expect(within(row).queryByRole('button')).not.toBeInTheDocument();
  });
});
