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
  branchId: 1,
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
    'settlement',
    'cancelSettlement',
    'checkEntries',
    'plans',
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
    ['Satış₺18.100,00', 'Gider-₺1.132,00', 'Günün farkı₺16.968,00'].forEach((text) =>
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
    expect(region('Satış')).toHaveTextContent('Bu gün için satış girilmemiş. “Satış ekle” ile başlayın.');
    expect(region('Gider')).toHaveTextContent('Bu gün için gider girilmemiş.');
    expect(screen.queryByText('Banka kesintisi')).not.toBeInTheDocument();
    expect(region('Bankaya yatanlar')).toHaveTextContent('Bu gün bankaya yatan yok.');
    expect(screen.queryByRole('region', { name: 'Kasa hareketleri' })).not.toBeInTheDocument();
  });

  test('ilk yükleme hatası boş gün sanılmaz, yeniden denenir', async () => {
    ledgerApi.day.mockRejectedValueOnce(new Error('Network Error'));
    await show();
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(screen.queryByRole('region', { name: 'Satış' })).not.toBeInTheDocument();
    await press(/Tekrar Dene/);
    expect(region('Satış')).toHaveTextContent('Köşe koltuk');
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

describe('kalabalık gün', () => {
  const manySales = (count) =>
    Array.from({ length: count }, (_, i) => ({ ...DAY.income[0], id: 900 + i, description: `Fiş ${i + 1}` }));
  const rows = () => within(region('Satış')).queryAllByText(/^Fiş /).length;

  test('liste kısa başlar, sayısı ve toplamı tam yazar, düğmeyle açılıp kapanır', async () => {
    ledgerApi.day.mockResolvedValue({ ...DAY, income: manySales(12) });
    await show();
    expect(rows()).toBe(8);
    expect(region('Satış')).toHaveTextContent('12 kayıt');
    await press('12 kaydın tümünü göster');
    expect(rows()).toBe(12);
    await press('Daha az göster');
    expect(rows()).toBe(8);
  });

  test('birkaç satır fazlası için gizleme yapılmaz', async () => {
    ledgerApi.day.mockResolvedValue({ ...DAY, income: manySales(10) });
    await show();
    expect(rows()).toBe(10);
    noButton(/tümünü göster/);
  });
});

describe('gün değiştirme', () => {
  test('takvimden seçilen güne gidilir, ileri tarih açılmaz', async () => {
    await show();
    const jumpTo = async (value) => {
      const input = screen.getByLabelText('Güne git');
      await act(async () => void fireEvent.change(input, { target: { value } }));
      await act(async () => void fireEvent.blur(input));
    };
    await jumpTo('2026-12-03');
    expect(heading()).toBe('3 Aralık Perşembe');
    expect(ledgerApi.day).toHaveBeenLastCalledWith({ date: '2026-12-03' });
    await jumpTo('2027-01-05');
    expect(heading()).toBe('3 Aralık Perşembe');
    await jumpTo(TODAY);
    noButton('Bugüne dön');
  });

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

  test('basılan düğme kaybolunca ya da kapanınca odak yeni günün başlığına geçer', async () => {
    await show();
    await press('Önceki gün');
    button('Bugüne dön').focus();
    await press('Bugüne dön');
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
    await press('Önceki gün');
    button('Sonraki gün').focus();
    await press('Sonraki gün');
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
  });

  test('gösterilen gün ekran okuyucuya, rakamları gelince duyurulur', async () => {
    await show();
    const answer = later();
    ledgerApi.day.mockReturnValueOnce(answer.promise);
    await press('Önceki gün');
    expect(screen.queryByText('27 Aralık Pazar gösteriliyor.')).not.toBeInTheDocument();
    await answer.answer(DAY);
    expect(screen.getByText('27 Aralık Pazar gösteriliyor.')).toBeInTheDocument();
  });

  test('aynı gün arkada yenilenirken yazı yalnızca uzun sürerse görünür', async () => {
    await show();
    jest.useFakeTimers();
    try {
      const answer = later();
      ledgerApi.day.mockReturnValueOnce(answer.promise);
      setupOf([MERKEZ, CARSI]); // Sunucunun her yanıtı yeni nesnedir, gün de yeniden istenir.
      await focusPage();
      expect(ledgerApi.day).toHaveBeenCalledTimes(2);
      expect(screen.queryByText('Yenileniyor…')).not.toBeInTheDocument();
      await act(async () => void jest.advanceTimersByTime(500));
      expect(screen.getByText('Yenileniyor…')).toBeInTheDocument();
      await answer.answer(DAY);
      expect(screen.queryByText('Yenileniyor…')).not.toBeInTheDocument();
    } finally {
      jest.useRealTimers();
    }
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

  test('yetki bu arada kalktıysa pencere açılmaz, sebebi söylenir', async () => {
    await show();
    setupOf(withLevel('VIEW'));
    await press('Satış ekle');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByText('Bu güne kayıt ekleyebileceğiniz bir yer kalmadı.')).toBeInTheDocument();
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

describe('yeni kayıt penceresi hazırlanırken', () => {
  const FRESH = { admin: false, hasAccess: true, levels: { 1: 'MANAGE' }, today: TODAY };
  const pressAndWait = async (name) => {
    const answer = later();
    ledgerApi.me.mockReturnValueOnce(answer.promise);
    ledgerApi.me.mockClear();
    await press(name);
    return answer;
  };
  const failed = 'Günün tarihi sunucudan alınamadı. Bağlantınızı kontrol edip yeniden basın.';

  test('basılan düğme "Açılıyor…" yazar, pencere ya da gün açan her şey bekler', async () => {
    await show();
    const answer = await pressAndWait('Satış ekle');
    expect(button('Açılıyor…')).toHaveAttribute('aria-busy', 'true');
    expect(button('Açılıyor…')).toBeEnabled(); // odak düğmede kalsın
    [
      'Gider ekle',
      'Önceki gün',
      'Kasadan bankaya yatır',
      `Para koy: ${MERKEZ_ROW}`,
      `Say ve kapat: ${MERKEZ_ROW}`,
      /Köşe koltuk/,
    ].forEach((name) => expect(button(name)).toBeDisabled());
    expect(screen.getByLabelText('Mağaza')).toBeDisabled();
    expect(screen.getByText('Pencere açılıyor…')).toBeInTheDocument();
    await answer.answer(FRESH);
    expect(screen.getByRole('dialog', { name: 'Satış ekle' })).toBeInTheDocument();
    expect(button('Satış ekle')).toBeEnabled();
    expect(button('Önceki gün')).toBeEnabled();
    expect(screen.queryByText('Pencere açılıyor…')).not.toBeInTheDocument();
  });

  test('kasa satırındaki düğme de bekler ve hangisine basıldığını gösterir', async () => {
    await show();
    const answer = await pressAndWait(`Para koy: ${MERKEZ_ROW}`);
    expect(button(`Açılıyor…: ${MERKEZ_ROW}`)).toHaveAttribute('aria-busy', 'true');
    expect(button('Para koy: Çarşı, Şube Kasası')).toBeDisabled();
    await answer.answer(FRESH);
    expect(screen.getByRole('dialog', { name: 'Kasaya para koy' })).toBeInTheDocument();
  });

  test('ikinci basış yeni istek ya da ikinci pencere açmaz', async () => {
    await show();
    const answer = await pressAndWait('Satış ekle');
    await press('Açılıyor…');
    await answer.answer(FRESH);
    expect(ledgerApi.me).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
  });

  test('günün tarihi alınamazsa pencere açılmaz, yeniden basılabilir', async () => {
    await show();
    ledgerApi.me.mockRejectedValueOnce(new Error('Network Error'));
    await press('Satış ekle');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByText(failed)).toBeInTheDocument();
    await press('Satış ekle');
    expect(screen.getByRole('dialog', { name: 'Satış ekle' })).toBeInTheDocument();
  });

  test('yanıt çok gecikirse beklemekten vazgeçer; geç gelen yanıt pencere açmaz', async () => {
    await show();
    jest.useFakeTimers();
    try {
      const answer = await pressAndWait('Satış ekle');
      await act(async () => void jest.advanceTimersByTime(7000));
      expect(button('Açılıyor…')).toBeInTheDocument();
      await act(async () => void jest.advanceTimersByTime(1000));
      expect(screen.getByText(failed)).toBeInTheDocument();
      expect(button('Satış ekle')).toBeEnabled();
      await answer.answer(FRESH);
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    } finally {
      jest.useRealTimers();
    }
  });
});

describe('neden eklenemediği', () => {
  const OPENS_TODAY = (level) => [
    { ...MERKEZ, level, registers: [{ ...register(11, 'Ana Kasa'), openingDate: TODAY }] },
  ];
  const NOT_OPENED =
    'Kart, havale ve bankadan ödenen girebilirsiniz; nakit için kasa bu tarihte henüz açılmamıştı. Açılış tarihi: 28.12.2026.';
  const NEEDS_MANAGE = 'Geçmiş güne yalnızca mağazayı yöneten kişi kayıt ekler.';

  test.each([
    ['yönetici', { admin: true }, null, NOT_OPENED],
    ['yöneten', {}, 'MANAGE', NOT_OPENED],
    ['kayıt giren', { levels: { 1: 'RECORD' } }, 'RECORD', NEEDS_MANAGE],
  ])('açılıştan önceki günde %s', async (_, me, level, reason) => {
    as(me);
    setupOf(OPENS_TODAY(level));
    await show();
    await press('Önceki gün');
    noButton('Kasadan bankaya yatır');
    expect(!!screen.queryByRole('button', { name: 'Satış ekle' })).toBe(reason === NOT_OPENED);
    expect(screen.getByText(reason)).toBeInTheDocument();
  });

  test('birden fazla kasada ilk açılış tarihi yazar', async () => {
    const opensLater = { ...register(12, 'Yeni Kasa'), openingDate: TODAY };
    setupOf([
      { ...MERKEZ, registers: [{ ...register(11, 'Ana Kasa'), openingDate: '2026-12-28' }, opensLater] },
    ]);
    await show();
    await press('Önceki gün');
    expect(
      screen.getByText(
        'Kart, havale ve bankadan ödenen girebilirsiniz; nakit için kasalar bu tarihte henüz açılmamıştı. İlk açılış tarihi: 28.12.2026.'
      )
    ).toBeInTheDocument();
  });

  const chooseEmpty = async (level, extra) => {
    setupOf([
      { ...MERKEZ, level },
      { ...CARSI, level, registers: [{ ...register(21, 'Eski'), active: false }], ...extra },
    ]);
    await show();
    await act(async () => write('Mağaza', '2'));
    noButton('Kasadan bankaya yatır');
  };

  test.each([
    ['yönetici', { admin: true }, null],
    ['yöneten', {}, 'MANAGE'],
  ])('etkin kasası olmayan mağazada %s kurulum ekranına yönlendirilir', async (_, me, level) => {
    as(me);
    await chooseEmpty(level);
    expect(screen.getByText(/seçtiğiniz mağazada etkin kasa yok/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('link', { name: 'Mağazalar ve yetkiler ekranından ekleyin' }));
    expect(screen.getByTestId('address')).toHaveTextContent('/gunluk/magazalar');
  });

  test('etkin kasası olmayan mağazada kayıt giren yöneticisine yönlendirilir', async () => {
    as({ levels: { 1: 'RECORD', 2: 'RECORD' } });
    await chooseEmpty('RECORD');
    expect(
      screen.getByText(
        'Kart, havale ve bankadan ödenen girebilirsiniz; nakit için seçtiğiniz mağazada etkin kasa yok. Yöneticinizden eklemesini isteyin.'
      )
    ).toBeInTheDocument();
    expect(
      screen.queryByRole('link', { name: 'Mağazalar ve yetkiler ekranından ekleyin' })
    ).not.toBeInTheDocument();
  });

  // Pasif mağazaya kasa eklemek de reddedilir; oraya yönlendirmek boşa uğraştırırdı.
  test('pasif mağazada kasa eklemesi istenmez', async () => {
    as({ admin: true });
    await chooseEmpty(null, { active: false });
    expect(screen.getByText('Seçtiğiniz mağaza pasif, yeni kayıt girilemez.')).toBeInTheDocument();
    noButton('Satış ekle');
  });

  test('yalnızca gören kişiye bir sebep yazılmaz', async () => {
    as({ levels: { 1: 'VIEW', 2: 'VIEW' } });
    await chooseEmpty('VIEW');
    expect(screen.queryByText(/etkin kasa yok/)).not.toBeInTheDocument();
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
    expect(screen.getByRole('dialog', { name: 'Merkez, Ana Kasa, gün sonu' })).toHaveTextContent('₺7.960,00');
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
    expect(screen.getByRole('dialog', { name: 'Merkez, Ana Kasa, günü aç' })).toBeInTheDocument();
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

  test('yazılabilen bütün kasalar kapandıysa nakit işlemi kalkar, sebebi yazılır; kart ve havale girilir', async () => {
    setupOf([MERKEZ]);
    withRegister({ closing, closable: false, locked: true });
    await show();
    noButton('Kasadan bankaya yatır');
    expect(
      screen.getByText(
        'Bugünün kasaları kapandı. Kart, havale ve bankadan ödenen girebilirsiniz; nakit için önce günü açmak gerekir.'
      )
    ).toBeInTheDocument();
    await press('Satış ekle');
    expect(screen.getByRole('radio', { name: 'Kredi kartı' })).toBeChecked();
  });

  test('mağazanın etkin kasası yokken de kart ve havale girilir', async () => {
    setupOf([{ ...MERKEZ, registers: MERKEZ.registers.map((own) => ({ ...own, active: false })) }]);
    await show();
    noButton('Kasadan bankaya yatır');
    await press('Satış ekle');
    expect(screen.getByRole('radio', { name: 'Kredi kartı' })).toBeChecked();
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

  test('ikinci kasanın günü kapandıysa "Aktar" çıkmaz', async () => {
    ledgerApi.day.mockResolvedValue({
      ...DAY,
      registers: [DAY.registers[0], { ...DAY.registers[1], locked: true }],
    });
    await show();
    noButton(`Aktar: ${MERKEZ_ROW}`);
    await press('Satış ekle');
    expect(screen.getByRole('option', { name: 'Çarşı, Şube Kasası (gün kapalı)' })).toBeDisabled();
    expect(screen.getByLabelText('Mağaza ve kasa')).toHaveValue('11');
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
    const [waiting, settled] = within(region('Satış')).getAllByRole('button');
    expect(waiting).toHaveTextContent(
      '10:12 Köşe koltuk Kredi kartı, Ziraat Bankası · Merkez Bankada bekliyor ₺14.900,00'
    );
    expect(settled).toHaveTextContent('Yattı');
  });

  test('birden fazla mağaza gösterilirken kasalar mağazasıyla, tek mağazada yalnız yazar', async () => {
    await show();
    expect(region('Satış')).toHaveTextContent('Nakit, Merkez, Ana Kasa');
    expect(region('Kasa hareketleri')).toHaveTextContent('Kasaya para konuldu, Merkez, Ana Kasa');
    await act(async () => write('Mağaza', '1'));
    expect(region('Satış')).toHaveTextContent('Nakit, Ana Kasa');
    // Karşı kasa başka mağazadaysa adı tek başına yanıltır.
    expect(region('Kasa hareketleri')).toHaveTextContent('Ana Kasa → Çarşı, Şube Kasası');
  });

  test('tek mağaza varsa kasaların yanına mağaza yazılmaz', async () => {
    setupOf([MERKEZ]);
    await show();
    expect(region('Satış')).toHaveTextContent('Nakit, Ana Kasa');
  });

  test('gece yarısını geçen kayıt, sayfa yeni günü gösterirken eski gününü söyler', async () => {
    ledgerApi.createEntry.mockImplementation(async (body) => ({ ...DAY.income[0], ...body }));
    await show();
    await press('Satış ekle');
    write('Tutar (₺)', '100');
    write('Mağaza ve kasa', '11');
    as({ today: '2026-12-29' });
    await focusPage();
    await press('Kaydet');
    expect(screen.getByText('Satış eklendi. 28 Aralık Pazartesi gününe yazıldı.')).toBeInTheDocument();
  });

  test('görülmeyen mağazanın adı iki kez yazılmaz', async () => {
    const hidden = { counterRegisterId: 99, counterRegisterName: 'Başka mağaza' };
    ledgerApi.day.mockResolvedValue({ ...DAY, transfers: [entry(7, 'REGISTER_TRANSFER', hidden)] });
    await show();
    expect(button(/Merkez, Ana Kasa → Başka mağaza Kasalar/)).toBeInTheDocument();
  });

  test('elden yatıran kişi yazar', async () => {
    await show();
    expect(region('Bankaya yatanlar')).toHaveTextContent('Elden yatırılan nakit, ayse');
  });

  test('sonradan girilen kaydın giriş saati günün saati gibi gösterilmez', async () => {
    ledgerApi.day.mockResolvedValue({ ...DAY, income: [{ ...DAY.income[0], date: '2026-12-20' }] });
    await show();
    expect(region('Satış')).not.toHaveTextContent('10:12');
  });

  test.each([
    [/Köşe koltuk/, 'Satışı düzelt'],
    [/Yemek/, 'Gideri düzelt'],
    [/Merkez, Ana Kasa → Ziraat Bankası/, 'Bankaya yatırmayı düzelt'],
    [/Para üstü/, 'Para koymayı düzelt'],
    [/Merkez, Ana Kasa → Çarşı, Şube Kasası/, 'Aktarımı düzelt'],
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

  test('banka ödemesi satırı kesintisini yazar, ödemenin içini açar; geri alınınca gün yenilenir', async () => {
    await show();
    const row = line(region('Bankaya yatanlar'), 'Ziraat Bankası kart ödemesi');
    expect(row).toHaveTextContent('₺24.108,00');
    expect(row).toHaveTextContent('Banka kesintisi ₺492,00');
    const [payout] = DAY.transfers;
    ledgerApi.settlement.mockResolvedValue({
      entry: payout,
      gross: 24600,
      sales: [{ ...DAY.income[0], amount: 24600 }],
      cancellable: true,
    });
    ledgerApi.cancelSettlement.mockResolvedValue({ entry: payout, sales: [], cancellable: false });
    await act(async () => void fireEvent.click(within(row).getByRole('button')));
    expect(ledgerApi.settlement).toHaveBeenCalledWith(4);
    expect(screen.getByRole('dialog', { name: 'Ziraat Bankası ödemesi' })).toHaveTextContent('Köşe koltuk');
    await press('Ödemeyi geri al');
    write('Geri alma sebebi', 'Yanlış tutar');
    ledgerApi.day.mockResolvedValue({ ...DAY, transfers: [] });
    await press('Ödemeyi geri al');
    expect(region('Bankaya yatanlar')).toHaveTextContent('Bu gün bankaya yatan yok.');
  });
});

describe('taksitler', () => {
  const COLLECTION = entry(20, 'INSTALMENT_COLLECTION', {
    method: 'CASH',
    amount: 2000,
    customerName: 'Ali Kaya',
    planId: 60,
  });
  const collected = () =>
    ledgerApi.day.mockResolvedValue({
      ...DAY,
      totals: { ...DAY.totals, collections: 2000, cashCollections: 2000 },
      collections: [COLLECTION],
    });

  test('tahsilat ayrı kartta ve özette durur, satışa eklenmez', async () => {
    collected();
    await show();
    const card = region('Taksit tahsilatı');
    expect(card).toHaveTextContent('Ali Kaya');
    expect(card).toHaveTextContent('Satış toplamına eklenmez');
    const summary = region('Günün özeti');
    expect(summary).toHaveTextContent('Satış₺18.100,00');
    expect(summary).toHaveTextContent('Taksit tahsilatı₺2.000,00');
    expect(region('Satış')).not.toHaveTextContent('Ali Kaya');
  });

  test('tahsilat yoksa boş kart çizilmez', async () => {
    await show();
    expect(screen.queryByRole('region', { name: 'Taksit tahsilatı' })).not.toBeInTheDocument();
  });

  test('satış mavi, tahsilat yeşil, gider kırmızı ve eksilidir', async () => {
    collected();
    await show();
    const summary = within(region('Günün özeti'));
    expect(summary.getByText('₺18.100,00')).toHaveClass('gunluk-sale');
    expect(summary.getByText('₺2.000,00')).toHaveClass('gunluk-in');
    expect(summary.getByText('-₺1.132,00')).toHaveClass('gunluk-out');
    expect(within(region('Gider')).getByText('-₺640,00')).toHaveClass('gunluk-out');
  });

  test('vadesi gelen ve geciken taksitler tek bağlantıdır, geçmiş günde ve yokken çıkmaz', async () => {
    const dueInstalments = { overdueCount: 2, overdueAmount: 3000, todayCount: 1, todayAmount: 500 };
    ledgerApi.day.mockResolvedValue({ ...DAY, dueInstalments });
    await show();
    const link = screen.getByRole('link', { name: /Taksitlere git/ });
    expect(link).toHaveTextContent('2 taksitli satışta gecikme var, ₺3.000,00');
    expect(link).toHaveTextContent('1 taksitli satışın vadesi bugün, ₺500,00');
    expect(link).toHaveAttribute('href', expect.stringMatching(/^\/gunluk\/taksitler/));
    await press('Önceki gün');
    expect(screen.queryByRole('link', { name: /Taksitlere git/ })).not.toBeInTheDocument();
    ledgerApi.day.mockResolvedValue({ ...DAY, dueInstalments: { overdueCount: 0, todayCount: 0 } });
    await press('Bugüne dön');
    expect(screen.queryByRole('link', { name: /Taksitlere git/ })).not.toBeInTheDocument();
  });

  test('mağaza seçiliyken bağlantı o mağazanın taksitlerini açar', async () => {
    const dueInstalments = { overdueCount: 2, overdueAmount: 3000, todayCount: 0, todayAmount: 0 };
    ledgerApi.day.mockResolvedValue({ ...DAY, dueInstalments });
    await show();
    const link = () => screen.getByRole('link', { name: /Taksitlere git/ });
    expect(link()).toHaveAttribute('href', '/gunluk/taksitler?state=DUE');
    await act(async () => write('Mağaza', '2'));
    expect(link()).toHaveAttribute('href', '/gunluk/taksitler?state=DUE&branchId=2');
  });

  test('"Taksit tahsil et" tahsilat penceresini açar', async () => {
    ledgerApi.plans.mockResolvedValue({ content: [], totalPages: 0, totalElements: 0, metadata: {} });
    await show();
    await press('Taksit tahsil et');
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
  });

  test('taksitli satış ödeme dağılımında yazar', async () => {
    ledgerApi.day.mockResolvedValue({ ...DAY, totals: { ...DAY.totals, instalmentSales: 5000 } });
    await show();
    expect(region('Günün özeti')).toHaveTextContent('Taksitli ₺5.000,00');
  });
});

describe('kontrol işareti', () => {
  const [CARD, CASH] = DAY.income;
  const CHECKED = { checkable: true, checkedAt: `${TODAY}T18:00:00`, checkedBy: 'mehmet' };
  const dayWith = (income, checks) => ({ ...DAY, income, checks });
  const box = (name) => screen.getByRole('checkbox', { name });
  const tick = (name) => act(async () => void fireEvent.click(box(name)));
  const WHO_CHECKS = 'Kontrolü mağazayı yöneten kişi yapar.';
  const CARD_BOX = /^Köşe koltuk/;
  const CASH_BOX = /^Satış, ₺3\.200,00/;
  const progress = () => region('Günün kontrolü');
  beforeEach(() =>
    ledgerApi.day.mockResolvedValue(
      dayWith(
        [
          { ...CARD, checkable: true, version: 4 },
          { ...CASH, ...CHECKED },
        ],
        { total: 8, checked: 1 }
      )
    )
  );

  test('kutu kaydı açmaz; işaret yanıttan önce görünür ve sayılır', async () => {
    await show();
    expect(progress()).toHaveTextContent('8 kaydın 1’i kontrol edildi');
    expect(box(CASH_BOX)).toBeChecked();
    const answer = later();
    ledgerApi.checkEntries.mockReturnValue(answer.promise);
    ledgerApi.day.mockClear();
    await tick(CARD_BOX);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(box(CARD_BOX)).toBeChecked();
    expect(progress()).toHaveTextContent('8 kaydın 2’si kontrol edildi');
    await answer.answer({ updated: [{ ...CARD, ...CHECKED, version: 4 }], skipped: [] });
    expect(ledgerApi.checkEntries.mock.calls).toEqual([
      [{ checked: true, entries: [{ id: 1, version: 4 }] }],
    ]);
    expect(box(CARD_BOX)).toBeChecked();
    expect(screen.getAllByTitle('mehmet kontrol etti, 28.12.2026 18:00')).toHaveLength(2);
    expect(ledgerApi.day).not.toHaveBeenCalled();
  });

  test('işaret kaldırılır', async () => {
    await show();
    ledgerApi.checkEntries.mockResolvedValue({
      updated: [{ ...CASH, checkable: true, checkedAt: null, checkedBy: null }],
      skipped: [],
    });
    await tick(CASH_BOX);
    expect(ledgerApi.checkEntries.mock.calls[0][0].checked).toBe(false);
    expect(box(CASH_BOX)).not.toBeChecked();
    expect(progress()).toHaveTextContent('8 kaydın hiçbiri kontrol edilmedi');
  });

  test('kaydedilemezse işaret geri döner ve sebebi söylenir', async () => {
    await show();
    ledgerApi.checkEntries.mockRejectedValue(new Error('Network Error'));
    await tick(CARD_BOX);
    expect(box(CARD_BOX)).not.toBeChecked();
    expect(progress()).toHaveTextContent('8 kaydın 1’i kontrol edildi');
    expect(screen.getByText(/^İşaret kaydedilemedi\. Sunucuya ulaşılamadı/)).toBeInTheDocument();
  });

  test('"Hepsini işaretle" kalanları gönderir; atlanan söylenir, gün yenilenir', async () => {
    const [saved, changed] = [
      { ...CARD, checkable: true },
      { ...CASH, checkable: true },
    ];
    ledgerApi.day.mockResolvedValue(dayWith([saved, changed], { total: 2, checked: 0 }));
    await show();
    ledgerApi.checkEntries.mockResolvedValue({ updated: [{ ...saved, ...CHECKED }], skipped: [2] });
    ledgerApi.day.mockResolvedValue(
      dayWith(
        [
          { ...saved, ...CHECKED },
          { ...changed, amount: 3300, version: 1 },
        ],
        { total: 2, checked: 1 }
      )
    );
    await press('Hepsini işaretle');
    expect(ledgerApi.checkEntries.mock.calls[0][0].entries.map(({ id }) => id)).toEqual([1, 2]);
    expect(screen.getByText(/^1 kayıt siz bakarken değiştiği için işaretlenmedi/)).toBeInTheDocument();
    expect(box(/^Satış, ₺3\.300,00/)).not.toBeChecked();
    expect(progress()).toHaveTextContent('2 kaydın 1’i kontrol edildi');
  });

  test('işaretlenecek kayıt kalmayınca düğme kalkar, odak sayfanın başına düşmez', async () => {
    ledgerApi.day.mockResolvedValue(dayWith([{ ...CARD, checkable: true }], { total: 1, checked: 0 }));
    await show();
    ledgerApi.checkEntries.mockResolvedValue({ updated: [{ ...CARD, ...CHECKED }], skipped: [] });
    button('Hepsini işaretle').focus();
    await press('Hepsini işaretle');
    noButton('Hepsini işaretle');
    expect(progress()).toHaveFocus();
  });

  test('yetkisi olmayan kişiye kutu değil, yapılmış işaret görünür', async () => {
    ledgerApi.day.mockResolvedValue(
      dayWith([CARD, { ...CASH, ...CHECKED, checkable: false }], { total: 2, checked: 1 })
    );
    await show();
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    expect(screen.getByText('mehmet kontrol etti, 28.12.2026 18:00')).toBeInTheDocument();
    noButton('Hepsini işaretle');
    expect(progress()).toHaveTextContent(WHO_CHECKS);
  });

  test('kutusu da işareti de olmayan günde boş kutu yeri ayrılmaz, kontrolü kimin yaptığı yazar', async () => {
    ledgerApi.day.mockResolvedValue(dayWith([CARD, CASH], { total: 8, checked: 0 }));
    await show();
    expect(line(region('Satış'), 'Köşe koltuk').innerHTML).not.toContain('gunluk-tick');
    expect(progress()).toHaveTextContent(`8 kaydın hiçbiri kontrol edilmedi${WHO_CHECKS}`);
  });

  test('işaretleyebilen kişiye ve tümü kontrol edilince kimin yaptığı yazılmaz', async () => {
    await show();
    expect(progress()).not.toHaveTextContent(WHO_CHECKS);
    ledgerApi.day.mockResolvedValue(
      dayWith([{ ...CASH, ...CHECKED, checkable: false }], { total: 1, checked: 1 })
    );
    await press('Önceki gün');
    expect(progress()).toHaveTextContent('Günün tek kaydı kontrol edildi');
    expect(progress()).not.toHaveTextContent(WHO_CHECKS);
  });

  // İşaretten önce istenen gün sonra gelirse kaydın işaretsiz hâlini taşır.
  test('işaret sırasında süren yenileme eski hâli getirirse gün yeniden okunur', async () => {
    await show();
    const [slow, mark] = [later(), later()];
    ledgerApi.day.mockReturnValueOnce(slow.promise);
    setupOf([MERKEZ, CARSI]);
    await focusPage();
    ledgerApi.checkEntries.mockReturnValue(mark.promise);
    await tick(CARD_BOX);
    ledgerApi.day.mockResolvedValue(
      dayWith(
        [
          { ...CARD, ...CHECKED },
          { ...CASH, ...CHECKED },
        ],
        { total: 8, checked: 2 }
      )
    );
    await mark.answer({ updated: [{ ...CARD, ...CHECKED }], skipped: [] });
    await slow.answer(dayWith([{ ...CARD, checkable: true }, CASH], { total: 8, checked: 0 }));
    expect(box(CARD_BOX)).toBeChecked();
    expect(progress()).toHaveTextContent('8 kaydın 2’si kontrol edildi');
  });
});
