import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import EntryModal from '../EntryModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

/** Satış penceresinin müşteri, kesinti, IBAN ve taksit bölümleri; gerisi EntryModal.test.js'te. */

const TODAY = '2026-12-30';
const MERKEZ = {
  id: 1,
  name: 'Merkez',
  level: 'MANAGE',
  active: true,
  registers: [{ id: 11, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
};
const BANKS = [
  { id: 5, name: 'Ziraat', active: true, iban: 'TR330006100519786457841326', commissionRate: 1.99 },
  { id: 6, name: 'İş Bankası', active: true, iban: null, commissionRate: 3 },
  { id: 7, name: 'Akbank', active: true, iban: null, commissionRate: null },
];
const SAVED = {
  id: 40,
  type: 'SALE',
  method: 'CARD',
  date: TODAY,
  createdAt: `${TODAY}T10:15:30`,
  amount: 10000,
  branchId: 1,
  branchName: 'Merkez',
  registerId: null,
  registerName: null,
  bankId: 5,
  bankName: 'Ziraat',
  categoryId: null,
  description: null,
  customerName: 'Ali Kaya',
  customerPhone: '05321112233',
  expectedCommission: 150,
  createdBy: 'ayse',
  editable: true,
  lockReason: null,
  version: 3,
};

const onSaved = jest.fn();
const onClose = jest.fn();
const Page = (props) =>
  useLedgerSetup().setup && (
    <EntryModal
      type="SALE"
      date={TODAY}
      branchId={null}
      onSaved={onSaved}
      onClose={onClose}
      onReload={async () => {}}
      {...props}
    />
  );
const show = async (props) => {
  render(
    <MemoryRouter>
      <AdminToastProvider>
        <LedgerSetupProvider>
          <Page {...props} />
        </LedgerSetupProvider>
      </AdminToastProvider>
    </MemoryRouter>
  );
  await screen.findByRole('dialog');
  await waitFor(() => expect(screen.queryByText('Geçmiş yükleniyor…')).not.toBeInTheDocument());
};
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const pick = (name) => fireEvent.click(screen.getByRole('radio', { name }));
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const dialog = () => screen.getByRole('dialog');
const sent = () => ledgerApi.createEntry.mock.calls.at(-1)[0];
const AMOUNT = 'Tutar (₺)';
const RATE = 'Komisyon oranı (%)';
const CUT = 'Kesilen komisyon (₺)';
const NET = 'Hesaba geçecek (₺)';
const NAME = 'Müşteri adı soyadı';
const DOWN = 'Peşinat (₺, yoksa boş bırakın)';
const wait = (ms) => act(async () => void jest.advanceTimersByTime(ms));

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  ['me', 'setup', 'createEntry', 'updateEntry', 'entryHistory', 'customers'].forEach((name) =>
    jest.spyOn(ledgerApi, name).mockResolvedValue([])
  );
  ledgerApi.me.mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: TODAY });
  ledgerApi.setup.mockResolvedValue({ branches: [MERKEZ], banks: BANKS, categories: [] });
  ledgerApi.createEntry.mockImplementation(async (body) => ({ ...SAVED, ...body }));
  ledgerApi.updateEntry.mockImplementation(async (id, body) => ({ ...SAVED, ...body }));
});

describe('kart kesintisi', () => {
  const card = async (amount = '10000', bank = 'Ziraat') => {
    await show();
    write(AMOUNT, amount);
    pick('Kredi kartı');
    pick(bank);
  };
  const expectCut = (cut, rate, net) => {
    expect(field(CUT)).toHaveValue(cut);
    expect(field(RATE)).toHaveValue(rate);
    expect(field(NET)).toHaveValue(net);
  };

  test.each([
    [CUT, '5530', ['5530', '15,8', '29.470,00']],
    [RATE, '15,8', ['5.530,00', '15,8', '29.470,00']],
    [NET, '29.470', ['5.530,00', '15,8', '29.470']],
  ])('%s yazılınca ötekiler hesaplanır ve aynı kesinti gönderilir', async (label, value, shown) => {
    await card('35000');
    write(label, value);
    expectCut(...shown);
    await press('Kaydet');
    expect(sent()).toMatchObject({ amount: 35000, expectedCommission: 5530 });
  });

  test('tutar düzeltilince yazılan alan kalır, ötekiler yeniden hesaplanır', async () => {
    await card('10000');
    write(NET, '9800');
    write(AMOUNT, '20000');
    expectCut('10.200,00', '51', '9800');
    write(CUT, '400');
    expectCut('400', '2', '19.600,00');
  });

  test('bankanın oranıyla dolar, hesaba geçecek yazar ve tutar olarak gönderilir', async () => {
    await card();
    expect(dialog()).toHaveTextContent('Karttan çekilen ₺10.000,00');
    expectCut('199,00', '1,99', '9.801,00');
    expect(dialog()).toHaveTextContent('Komisyon, banka parayı yatırınca gider yazılır.');
    await press('Kaydet');
    expect(sent()).toMatchObject({ method: 'CARD', bankId: 5, amount: 10000, expectedCommission: 199 });
  });

  test('kişi yazmadıkça banka ve tutar değişince yeniden hesaplanır', async () => {
    await card();
    pick('İş Bankası');
    expectCut('300,00', '3', '9.700,00');
    write(AMOUNT, '20000');
    expectCut('600,00', '3', '19.400,00');
    pick('Akbank'); // oranı girilmemiş
    expectCut('', '', '');
    await press('Kaydet');
    expect(sent()).toMatchObject({ bankId: 7, expectedCommission: null });
  });

  test('kişinin yazdığı kesinti banka ve tutar değişince ezilmez', async () => {
    await card();
    write(CUT, '250');
    pick('İş Bankası');
    write(AMOUNT, '20000');
    expect(field(CUT)).toHaveValue('250');
    await press('Kaydet');
    expect(sent()).toMatchObject({ bankId: 6, expectedCommission: 250 });
  });

  test('silinen kesinti geri gelmez, girilmemiş sayılır', async () => {
    await card();
    write(RATE, '');
    // Net bilinmiyor; çekilenin tamamı hesaba geçecek sanılmamalı.
    expectCut('', '', '');
    await press('Kaydet');
    expect(sent().expectedCommission).toBeNull();
  });

  test.each([
    [RATE, '100', 'Komisyon, tutardan küçük olmalı.'],
    [RATE, 'iki', 'Komisyon oranını sayı olarak yazın, örneğin 1,99.'],
    [CUT, '10000', 'Komisyon, tutardan küçük olmalı.'],
    [CUT, 'iki', 'Komisyonu tutar olarak yazın, örneğin 200,00.'],
    [NET, '10000,01', 'Hesaba geçecek tutar, karttan çekilenden fazla olamaz.'],
    [NET, '0', 'Hesaba geçecek tutar 0’dan büyük olmalı.'],
    [NET, 'iki', 'Hesaba geçecek tutarı sayı olarak yazın, örneğin 9.800,00.'],
  ])('%s alanına %s yazılırsa kaydedilmez', async (label, value, reason) => {
    await card();
    write(label, value);
    await press('Kaydet');
    expect(screen.getByText(reason)).toBeInTheDocument();
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
  });

  test('karttan nakde dönünce kesinti gönderilmez', async () => {
    await card();
    pick('Nakit');
    await press('Kaydet');
    expect(sent()).toMatchObject({ method: 'CASH', bankId: null, expectedCommission: null });
  });

  test('kayıtlı kesinti bankanın oranıyla değiştirilmez', async () => {
    await show({ entry: SAVED });
    expect(field(RATE)).toHaveValue('1,5');
    await press('Kaydet');
    expect(ledgerApi.updateEntry.mock.calls[0][1]).toMatchObject({ expectedCommission: 150 });
  });

  // 50 ₺'nin %1,79'u kuruşa yuvarlanınca %1,8 görünür; o oran 5.000 ₺'de 50 kuruş fazla keser.
  test('yuvarlanmış kesinti bankanın oranıyla açılır, tutar düzeltilince bankanın oranı uygulanır', async () => {
    const banks = [{ ...BANKS[0], commissionRate: 1.79 }];
    ledgerApi.setup.mockResolvedValue({ branches: [MERKEZ], banks, categories: [] });
    await show({ entry: { ...SAVED, amount: 50, expectedCommission: 0.9 } });
    expect(field(RATE)).toHaveValue('1,79');
    expect(field(CUT)).toHaveValue('0,90');
    write(AMOUNT, '5000');
    await press('Kaydet');
    expect(ledgerApi.updateEntry.mock.calls[0][1]).toMatchObject({ amount: 5000, expectedCommission: 89.5 });
  });

  test('kilitli satışta üç alan da kapalıdır ve yazın denmez', async () => {
    await show({ entry: { ...SAVED, editable: false, lockReason: 'Bu günün kasası kapatılmış.' } });
    expectCut('150,00', '1,5', '9.850,00');
    [CUT, RATE, NET].forEach((label) => expect(field(label)).toBeDisabled());
    expect(dialog()).not.toHaveTextContent('Birini yazın');
  });

  test('kesintisi girilmemiş eski satış açılınca kendiliğinden kesinti yazılmaz', async () => {
    await show({ entry: { ...SAVED, expectedCommission: null } });
    expect(field(RATE)).toHaveValue('');
    await press('Kaydet');
    expect(ledgerApi.updateEntry.mock.calls[0][1].expectedCommission).toBeNull();
  });
});

describe('havalede IBAN', () => {
  const copyWith = (writeText) =>
    Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText } });

  test('dörderli yazar, boşluksuz kopyalanır; IBAN’ı olmayan bankada çıkmaz', async () => {
    const writeText = jest.fn().mockResolvedValue();
    copyWith(writeText);
    await show({ preset: { method: 'TRANSFER', bankId: 5 } });
    expect(dialog()).toHaveTextContent('TR33 0006 1005 1978 6457 8413 26');
    await press('Kopyala, Ziraat IBAN’ı');
    expect(writeText).toHaveBeenCalledWith('TR330006100519786457841326');
    expect(await screen.findByText('Kopyalandı.')).toBeInTheDocument();
    pick('İş Bankası');
    expect(screen.queryByRole('button', { name: /^Kopyala/ })).not.toBeInTheDocument();
  });

  test('kopyalanamazsa kopyalandı denmez', async () => {
    copyWith(jest.fn().mockRejectedValue(new Error('izin yok')));
    await show({ preset: { method: 'TRANSFER', bankId: 5 } });
    await press('Kopyala, Ziraat IBAN’ı');
    expect(screen.getByText(/^Kopyalanamadı/)).toBeInTheDocument();
  });
});

describe('müşteri', () => {
  const OPTIONAL = `${NAME} (isteğe bağlı)`;
  beforeEach(() => jest.useFakeTimers());
  afterEach(() => jest.useRealTimers());
  const type = async (text) => {
    write(OPTIONAL, text);
    await wait(300);
  };
  const names = () => screen.queryAllByRole('option', { name: /Kaya|Ak/ }).map((item) => item.textContent);

  test('yazınca önerir; klavyeyle seçilen kişinin telefonu da dolar, pencere kaydedilmez', async () => {
    ledgerApi.customers.mockResolvedValue([
      { name: 'Ali Kaya', phone: '05321112233', registered: true },
      { name: 'Alp Ak', phone: null, registered: false },
    ]);
    await show();
    await type('a');
    expect(ledgerApi.customers).not.toHaveBeenCalled();
    await type('al');
    expect(ledgerApi.customers.mock.calls).toEqual([['al']]);
    expect(names()).toEqual(['Ali Kaya 05321112233 Kayıtlı müşteri', 'Alp Ak  ']);
    const input = field(OPTIONAL);
    expect(input).toHaveAttribute('aria-expanded', 'true');
    fireEvent.keyDown(input, { key: 'ArrowDown' });
    expect(input).toHaveAttribute('aria-activedescendant', screen.getAllByRole('option')[0].id);
    expect(fireEvent.keyDown(input, { key: 'Enter' })).toBe(false); // form gönderimi engellendi
    expect(input).toHaveValue('Ali Kaya');
    expect(field('Telefon')).toHaveValue('05321112233');
    expect(names()).toEqual([]);
    await wait(1000);
    expect(ledgerApi.customers).toHaveBeenCalledTimes(1);
  });

  test('Esc önce yalnızca öneri listesini kapatır', async () => {
    ledgerApi.customers.mockResolvedValue([{ name: 'Ali Kaya', phone: null }]);
    await show();
    await type('ali');
    fireEvent.keyDown(field(OPTIONAL), { key: 'Escape' });
    expect(names()).toEqual([]);
    expect(onClose).not.toHaveBeenCalled();
    fireEvent.keyDown(field(OPTIONAL), { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  test('geç gelen eski öneri yenisinin yerine geçmez, öneri gelmezse yazılan ad kaydedilir', async () => {
    let answer;
    ledgerApi.customers.mockReturnValueOnce(new Promise((done) => (answer = done)));
    ledgerApi.customers.mockRejectedValueOnce(new Error('Network Error'));
    await show();
    await type('al');
    await type('veli');
    await act(async () => answer([{ name: 'Ali Kaya', phone: null }]));
    expect(names()).toEqual([]);
    write(AMOUNT, '100');
    await press('Kaydet');
    expect(sent()).toMatchObject({ customerName: 'veli', customerPhone: null });
  });
});

describe('taksitli satış', () => {
  const instalment = async (amount = '12000') => {
    await show();
    write(AMOUNT, amount);
    pick('Taksitli');
  };

  test('peşinat ve beş taksit: özet yazar, plan ve peşinat birlikte gönderilir', async () => {
    await instalment();
    write(NAME, ' Ali Kaya ');
    write(DOWN, '2000');
    pick('Diğer');
    write('Taksit sayısı', '5');
    expect(screen.getByText('5 taksit, ayda ₺2.000,00, ilk vade 30 Oca')).toBeInTheDocument();
    await press('Kaydet');
    expect(sent()).toMatchObject({
      method: 'INSTALMENT',
      amount: 12000,
      bankId: null,
      expectedCommission: null,
      customerName: 'Ali Kaya',
      downPayment: { amount: 2000, method: 'CASH', bankId: null, expectedCommission: null },
      instalments: [
        { dueDate: '2027-01-30', amount: 2000 },
        { dueDate: '2027-02-28', amount: 2000 },
        { dueDate: '2027-03-30', amount: 2000 },
        { dueDate: '2027-04-30', amount: 2000 },
        { dueDate: '2027-05-30', amount: 2000 },
      ],
    });
  });

  test('ad ve taksit sayısı olmadan kaydedilmez', async () => {
    await instalment();
    await press('Kaydet');
    expect(screen.getByText('Müşterinin adını soyadını yazın.')).toBeInTheDocument();
    expect(screen.getByText('Taksit sayısını seçin.')).toBeInTheDocument();
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
  });

  test('kartla peşinatın kendi bankası ve kesintisi vardır', async () => {
    await instalment();
    write(NAME, 'Ali Kaya');
    pick('2');
    write(DOWN, '1000');
    const down = screen.getByRole('radiogroup', { name: 'Peşinat nasıl ödendi' });
    fireEvent.click(within(down).getByRole('radio', { name: 'Kredi kartı' }));
    await press('Kaydet');
    expect(screen.getByText('Peşinatın yattığı bankayı seçin.')).toBeInTheDocument();
    pick('İş Bankası');
    expect(field(NET)).toHaveValue('970,00');
    await press('Kaydet');
    expect(sent()).toMatchObject({
      bankId: null,
      expectedCommission: null,
      downPayment: { amount: 1000, method: 'CARD', bankId: 6, expectedCommission: 30 },
    });
  });

  test.each([
    ['12000', 'Peşinat tutardan küçük olmalı. Tamamı ödendiyse başka bir ödeme şekli seçin.'],
    ['iki bin', 'Peşinatı sayı olarak yazın, yoksa boş bırakın.'],
  ])('peşinat %s: kaydedilmez', async (down, reason) => {
    await instalment();
    write(NAME, 'Ali Kaya');
    pick('3');
    write(DOWN, down);
    await press('Kaydet');
    expect(screen.getByText(reason)).toBeInTheDocument();
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
  });

  test('ilk vade satış gününden önce, peşinat varsa satış günü olamaz', async () => {
    await instalment();
    write(NAME, 'Ali Kaya');
    pick('3');
    write('İlk vade', TODAY);
    write(DOWN, '100');
    await press('Kaydet');
    expect(screen.getByText('İlk vade, peşinatın alındığı günden sonra olmalı.')).toBeInTheDocument();
    write(DOWN, '');
    write('İlk vade', '2026-12-29');
    expect(screen.getByText('İlk vade satış gününden önce olamaz.')).toBeInTheDocument();
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
  });

  test('elle düzeltilen planın toplamı tutmazsa kaydedilmez, eşit bölününce kaydedilir', async () => {
    await instalment('300');
    write(NAME, 'Ali Kaya');
    pick('3');
    await press('Planı gör ve düzenle');
    write('1. tutar (₺)', '150');
    expect(dialog()).toHaveTextContent('₺300,00 olmalı, ₺50,00 fazla.');
    await press('Kaydet');
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
    await press('Yeniden eşit böl');
    await press('Kaydet');
    expect(sent().instalments.map(({ amount }) => amount)).toEqual([100, 100, 100]);
  });

  test('kapalı plandaki hata, kaydetme denenince görünür', async () => {
    await instalment('300');
    write(NAME, 'Ali Kaya');
    pick('3');
    await press('Planı gör ve düzenle');
    write('1. tutar (₺)', '150');
    await press('Planı gizle');
    expect(screen.queryByLabelText('1. tutar (₺)')).not.toBeInTheDocument();
    expect(screen.getByText('Taksitlerin toplamı ₺300,00 olmalı, ₺50,00 fazla.')).toBeInTheDocument();
    await press('Kaydet');
    expect(field('1. tutar (₺)')).toBeInTheDocument();
  });

  // Tutar tuttuğu anda bölüm kapanıyor, odak ve telefonun klavyesi gidiyordu.
  test('kaydetmenin açtığı plan, hata yazarken çözülünce kapanmaz; kişi kapatır', async () => {
    await instalment('3000');
    write(NAME, 'Ali Kaya');
    pick('2');
    await press('Planı gör ve düzenle');
    write('1. tutar (₺)', '1000');
    await press('Planı gizle');
    await press('Kaydet');
    act(() => field('1. tutar (₺)').focus());
    write('1. tutar (₺)', '1500');
    expect(field('1. tutar (₺)')).toHaveFocus();
    write('1. tutar (₺)', '1000');
    await press('Planı gizle');
    expect(screen.queryByLabelText('1. tutar (₺)')).not.toBeInTheDocument();
    await press('Kaydet');
    expect(field('1. tutar (₺)')).toBeInTheDocument();
  });

  test('tutar silinip yeniden yazılırken açık plan açık kalır', async () => {
    await instalment('3000');
    pick('2');
    await press('Planı gör ve düzenle');
    write(AMOUNT, '');
    write(AMOUNT, '4000');
    expect(field('1. tutar (₺)')).toHaveValue('2.000,00');
  });

  test('taksitliden nakde dönünce plan ve peşinat gönderilmez', async () => {
    await instalment();
    write(DOWN, '100');
    pick('3');
    const methods = screen.getByRole('radiogroup', { name: 'Nasıl ödendi' });
    fireEvent.click(within(methods).getByRole('radio', { name: 'Nakit' }));
    await press('Kaydet');
    expect(sent()).toMatchObject({ method: 'CASH' });
    expect(sent()).not.toHaveProperty('instalments');
    expect(sent()).not.toHaveProperty('downPayment');
  });
});

describe('kayıtlı satış', () => {
  const PLANNED = { ...SAVED, method: 'INSTALMENT', bankId: null, bankName: null, expectedCommission: null };

  test('kapalı günde gün sonu farkı uyarısı çıkmaz; taksitli satış nakdi değiştirmez', async () => {
    const closedDay = { date: PLANNED.date, registerIds: [11] };
    await show({ entry: { ...PLANNED, registerId: 11, dayClosed: false }, closedDay });
    expect(screen.queryByText(/yeniden hesaplanır/)).not.toBeInTheDocument();
  });

  test('taksitli satışın tutarı ve ödeme şekli değişmez, planına bağlantı verir', async () => {
    await show({ entry: PLANNED });
    expect(field(AMOUNT)).toBeDisabled();
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Taksit planını açın' })).toHaveAttribute(
      'href',
      '/gunluk/taksitler?plan=40'
    );
    write('Açıklama (isteğe bağlı)', 'Koltuk');
    await press('Kaydet');
    const [, body] = ledgerApi.updateEntry.mock.calls[0];
    expect(body).toMatchObject({ method: 'INSTALMENT', amount: 10000, description: 'Koltuk', version: 3 });
    expect(body).not.toHaveProperty('instalments');
  });

  test('başka satış taksitliye çevrilemez', async () => {
    await show({ entry: SAVED });
    expect(screen.queryByRole('radio', { name: 'Taksitli' })).not.toBeInTheDocument();
  });
});

describe('yanıtı kaybolan taksitli satış', () => {
  const start = async () => {
    await show();
    write(AMOUNT, '300');
    pick('Taksitli');
    write(NAME, 'Ali Kaya');
    pick('3');
    ledgerApi.createEntry.mockRejectedValueOnce(new Error('Network Error'));
    ledgerApi.createEntry.mockImplementation(async ({ instalments, downPayment, ...body }) => ({
      ...SAVED,
      planId: SAVED.id, // Sunucu planın kendisine kendi kimliğini yazar.
      ...body,
    }));
    await press('Kaydet');
  };

  test('aynı planla yeniden gönderilince başarı sayılır', async () => {
    await start();
    await press('Kaydet');
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  // Sunucu ilk planı yazmış olabilir; kişi altı taksit yazıldığını sanmamalı.
  test('plan değiştirilip gönderilirse ilk kaydın geçerli olduğu söylenir', async () => {
    await start();
    pick('6');
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('İlk denemeniz ₺300,00 olarak kaydedilmiş');
    expect(screen.getByRole('alert')).not.toHaveTextContent('ayrıca girin');
    expect(field(AMOUNT)).toBeDisabled();
  });
});
