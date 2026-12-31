import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import '../BankPage'; // lazy sayfanın ilk derlenmesi ilk testin bekleme süresine girmesin
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));
jest.mock('../DayPage', () => ({ __esModule: true, default: () => null }));
jest.mock('../SetupPage', () => ({ __esModule: true, default: () => null }));

const TODAY = '2026-12-28';
const store = (id, name) => ({
  id,
  name,
  active: true,
  level: 'MANAGE',
  registers: [{ id: id * 10, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
});
const ZIRAAT = { id: 5, name: 'Ziraat Bankası', active: true };
const IS = { id: 6, name: 'İş Bankası', active: true };
const ESKI = { id: 4, name: 'Eski Banka', active: false };
const entry = (id, type, extra) => ({
  id,
  type,
  method: type === 'SALE' ? 'CARD' : null,
  date: '2026-12-26',
  createdAt: '2026-12-26T10:00:00',
  amount: 100,
  branchId: 1,
  branchName: 'Merkez',
  registerId: 10,
  registerName: 'Ana Kasa',
  counterRegisterId: null,
  bankId: 5,
  bankName: 'Ziraat Bankası',
  categoryId: null,
  description: null,
  settled: false,
  commission: 0,
  refundDeducted: 0,
  createdBy: 'ayse',
  cancelledAt: null,
  editable: true,
  lockReason: null,
  version: 0,
  ...extra,
});
const KOLTUK = entry(1, 'SALE', { amount: 18400.1, date: '2026-12-25', description: 'Koltuk takımı' });
const CARSI_SALE = entry(2, 'SALE', {
  amount: 6200.2,
  branchId: 2,
  branchName: 'Çarşı',
  registerId: 20,
  description: 'Orta sehpa',
});
const DEVREDEN = entry(3, 'OPENING_RECEIVABLE', {
  amount: 5000,
  branchId: null,
  branchName: null,
  registerId: null,
  registerName: null,
});
const waiting = (entries, total) => ({ bankId: 5, bankName: 'Ziraat Bankası', total, entries });
const PENDING = [waiting([KOLTUK, CARSI_SALE], 24600.3)];
const payout = (id, extra) =>
  entry(id, 'BANK_SETTLEMENT', {
    date: TODAY,
    amount: 38000,
    commission: 650.5,
    branchId: null,
    branchName: null,
    registerId: null,
    ...extra,
  });
const pageOf = (content, totalPages = 1, page = 0) => ({
  content,
  page,
  totalPages,
  totalElements: content.length,
  metadata: { totals: {} },
});

const movementsOf = (content, totals, totalPages = 1) => ({
  ...pageOf(content, totalPages),
  metadata: { totals: { in: 0, out: 0, balance: null, openingDate: null, ...totals } },
});

const as = (me) =>
  ledgerApi.me.mockResolvedValue({
    admin: false,
    hasAccess: true,
    levels: { 1: 'MANAGE', 2: 'MANAGE' },
    today: TODAY,
    ...me,
  });
const setupOf = (banks) =>
  ledgerApi.setup.mockResolvedValue({
    branches: [store(1, 'Merkez'), store(2, 'Çarşı')],
    banks,
    categories: [],
  });
const Address = () => <p data-testid="address">{useLocation().pathname}</p>;
const show = async () => {
  render(
    <MemoryRouter initialEntries={['/gunluk/bankalar']}>
      <AdminToastProvider>
        <GunlukLayout />
      </AdminToastProvider>
      <Address />
    </MemoryRouter>
  );
  await screen.findByRole('heading', { level: 1 }, { timeout: 4000 });
  await waitFor(() => expect(screen.queryByText(/^(Yükleniyor|Yenileniyor)…$/)).not.toBeInTheDocument());
};
const button = (name) => screen.getByRole('button', { name });
const noButton = (name) => expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
const press = (name) => act(async () => void fireEvent.click(button(name)));
const region = (name) => screen.getByRole('region', { name });
const waitingCard = () => region(/bekleyen kart parası/);
const payoutsCard = () => region(/yatan toplu ödemeler/);
const write = (label, value) =>
  act(async () => void fireEvent.change(screen.getByLabelText(label), { target: { value } }));
const box = (name) => screen.getByRole('checkbox', { name });
const tick = (name) => act(async () => void fireEvent.click(box(name)));
const focusPage = () => act(async () => void window.dispatchEvent(new Event('focus')));
const later = () => {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, answer: (value) => act(async () => resolve(value)) };
};
const refused = (errorCode, message = 'Sunucunun sebebi', status = 409) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });
const PAY = /^Yatan parayı işle/;
const ALL = 'Hepsini seç';
const KOLTUK_BOX = '25 Ara, Merkez, Koltuk takımı, ₺18.400,10 seç';
const KOLTUK_NAME = '25 Ara, Merkez, Koltuk takımı, ₺18.400,10 kaydını aç';
const SEHPA_BOX = '26 Ara, Çarşı, Orta sehpa, ₺6.200,20 seç';
const lastEntriesQuery = () => ledgerApi.entries.mock.calls.at(-1)[0];

beforeEach(() => {
  Element.prototype.scrollIntoView = jest.fn(); // jsdom'da yoktur.
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  [
    'me',
    'setup',
    'pending',
    'entries',
    'settle',
    'settlement',
    'cancelSettlement',
    'entryHistory',
    'day',
    'plans',
    'createEntry',
    'cancelEntry',
    'saveBank',
    'bankMovements',
  ].forEach((name) => jest.spyOn(ledgerApi, name).mockResolvedValue([]));
  as();
  setupOf([ESKI, ZIRAAT, IS]);
  ledgerApi.pending.mockResolvedValue(PENDING);
  ledgerApi.entries.mockResolvedValue(pageOf([payout(90)]));
  ledgerApi.day.mockResolvedValue({ registers: [] });
  ledgerApi.plans.mockResolvedValue(pageOf([], 0));
  ledgerApi.bankMovements.mockResolvedValue(movementsOf([]));
});

describe('banka kartları', () => {
  const cards = () => within(region('Bankalar')).getAllByRole('button', { name: /Bekleyen kart parası/ });
  const card = (name) => within(region('Bankalar')).getByRole('group', { name });

  test('tanımlı bankaların hepsi görünür, bekleyeni olmayan sıfırdır, pasif sondadır', async () => {
    await show();
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('Bankalar');
    expect(screen.getByText(/^Bankalarda bekleyen/)).toHaveTextContent('Bankalarda bekleyen ₺24.600,30.');
    expect(cards().map(({ textContent }) => textContent)).toEqual([
      'Ziraat Bankası Bekleyen kart parası ₺24.600,30 2 satış bekliyor',
      'İş Bankası Bekleyen kart parası ₺0,00 Yatmayı bekleyen ödeme yok',
      'Eski Banka (pasif) Bekleyen kart parası ₺0,00 Yatmayı bekleyen ödeme yok',
    ]);
    expect(cards()[0]).toHaveAttribute('aria-pressed', 'true');
  });

  test('bankanın toplamı sunucudan gelir, satırlardan toplanmaz', async () => {
    ledgerApi.pending.mockResolvedValue([waiting([KOLTUK], 99)]);
    await show();
    expect(cards()[0]).toHaveTextContent('₺99,00');
  });

  test('beklenen net kesinti girilmişse yazar, kesinti ve net tabloda görünür', async () => {
    const sale = { ...KOLTUK, amount: 10000, expectedCommission: 200 };
    const collection = entry(7, 'INSTALMENT_COLLECTION', {
      method: 'CARD',
      amount: 500,
      customerName: 'Ayşe Yılmaz',
      expectedCommission: null,
    });
    ledgerApi.pending.mockResolvedValue([{ ...waiting([sale, collection], 10500), expectedNet: 10300 }]);
    await show();
    expect(cards()[0]).toHaveTextContent('1 satış ve 1 tahsilat bekliyor Hesaba geçecek ₺10.300,00');
    expect(screen.getByText(/^Bankalarda bekleyen/)).toHaveTextContent('hesaba geçecek ₺10.300,00');
    const rows = within(waitingCard()).getAllByRole('row').slice(1);
    const tail = (row) =>
      within(row)
        .getAllByRole('cell')
        .slice(-2)
        .map(({ textContent }) => textContent);
    expect(tail(rows[0])).toEqual(['-₺200,00', '₺9.800,00']);
    // Girilmeyen kesinti sıfırmış gibi gösterilmez.
    expect(tail(rows[1])).toEqual(['—', '₺500,00']);
    expect(rows[1]).toHaveTextContent('Ayşe Yılmaz, tahsilat');
  });

  test('IBAN kartta görünür ve boşluksuz kopyalanır', async () => {
    const writeText = jest.fn().mockResolvedValue();
    Object.assign(navigator, { clipboard: { writeText } });
    setupOf([{ ...ZIRAAT, iban: 'TR330006100519786457841326' }, IS]);
    await show();
    expect(card('Ziraat Bankası')).toHaveTextContent('TR33 0006 1005 1978 6457 8413 26');
    await act(
      async () =>
        void fireEvent.click(
          within(card('Ziraat Bankası')).getByRole('button', { name: 'Kopyala, Ziraat Bankası IBAN’ı' })
        )
    );
    expect(writeText).toHaveBeenCalledWith('TR330006100519786457841326');
  });

  // Müşteri havale ile girdiği tahsilatı bu ekranda bulamadı: kartta yalnızca bekleyen kart parası vardı.
  test('havale ile gelen tahsilat kartta görünür, basınca o bankanın bu ayki hareketleri açılır', async () => {
    const collection = entry(40, 'INSTALMENT_COLLECTION', {
      method: 'TRANSFER',
      amount: 2500,
      customerName: 'Nur Aksoy',
      bankId: 6,
      bankName: 'İş Bankası',
    });
    ledgerApi.bankMovements.mockImplementation(async (id) =>
      id === 6 ? movementsOf([{ entry: collection, direction: 'IN' }], { in: 2500 }) : movementsOf([])
    );
    await show();
    expect(card('İş Bankası')).toHaveTextContent(
      'Bu ay hesaba giren Havale, virman, yatan nakit ve kart parası ₺2.500,00'
    );
    expect(card('Ziraat Bankası')).toHaveTextContent(
      'Bu ay hesaba giren Havale, virman, yatan nakit ve kart parası ₺0,00'
    );
    await act(
      async () =>
        void fireEvent.click(within(card('İş Bankası')).getByRole('button', { name: /^Bu ay hesaba giren/ }))
    );
    expect(ledgerApi.bankMovements).toHaveBeenLastCalledWith(6, { from: '2026-12-01', to: TODAY, page: 0 });
    expect(region('İş Bankası, hesap hareketleri')).toHaveTextContent('Nur Aksoy');
    expect(screen.getByRole('heading', { name: 'İş Bankası, hesap hareketleri' })).toHaveFocus();
  });

  describe('kayıtlara göre bakiye', () => {
    const WITH_OPENING = {
      ...ZIRAAT,
      iban: 'TR330006100519786457841326',
      openingBalance: 100,
      openingDate: TODAY,
    };
    const NO_OPENING = { ...IS, iban: null, openingBalance: null, openingDate: null };

    test('yöneticiye sunucudan gelir; başlangıcı olmayana sayı yazılmaz, girmesi önerilir', async () => {
      as({ admin: true });
      setupOf([WITH_OPENING, NO_OPENING]);
      ledgerApi.bankMovements.mockResolvedValue(movementsOf([], { balance: -350.5 }));
      await show();
      expect(card('Ziraat Bankası')).toHaveTextContent(
        'Bu ay hesaba giren Havale, virman, yatan nakit ve kart parası ₺0,00'
      );
      expect(card('Ziraat Bankası')).toHaveTextContent(
        'Kayıtlara göre bakiye Başlangıç + giren − çıkan -₺350,50'
      );
      expect(card('İş Bankası')).not.toHaveTextContent('Kayıtlara göre bakiye');
      await press('Başlangıç bakiyesi ekle');
      expect(screen.getByRole('dialog', { name: 'Bankayı düzelt' })).toBeInTheDocument();
      expect(screen.getByLabelText('Banka adı')).toHaveValue('İş Bankası');
    });

    test('okunamazsa sıfır değil "alınamadı" yazar, ötekiler etkilenmez', async () => {
      as({ admin: true });
      setupOf([WITH_OPENING, { ...IS, openingBalance: 1, openingDate: TODAY }]);
      ledgerApi.bankMovements.mockImplementation(async (id) => {
        if (id === 5) throw new Error('Network Error');
        return movementsOf([], { balance: 42 });
      });
      await show();
      expect(card('Ziraat Bankası')).toHaveTextContent(
        'Bu ay hesaba giren Havale, virman, yatan nakit ve kart parası alınamadı'
      );
      expect(card('Ziraat Bankası')).toHaveTextContent(
        'Kayıtlara göre bakiye Başlangıç + giren − çıkan alınamadı'
      );
      expect(card('İş Bankası')).toHaveTextContent('Kayıtlara göre bakiye Başlangıç + giren − çıkan ₺42,00');
    });

    test('yönetici olmayana bakiye ve eksik bilgi düğmesi çıkmaz', async () => {
      setupOf([ZIRAAT, NO_OPENING]);
      await show();
      expect(region('Bankalar')).not.toHaveTextContent('akiye');
    });
  });

  test('pasif bankanın bekleyen satışı seçilip işlenebilir', async () => {
    ledgerApi.pending.mockResolvedValue([
      { ...waiting([{ ...KOLTUK, bankId: 4 }], 18400.1), bankId: 4, bankName: 'Eski Banka' },
    ]);
    await show();
    await press(/^Eski Banka/);
    await tick(ALL);
    await press(PAY);
    expect(screen.getByRole('dialog', { name: 'Eski Banka ödemesi' })).toHaveTextContent('1 satış');
  });

  test('banka değişince seçim sıfırlanır, ödemeler o banka için istenir', async () => {
    await show();
    await tick(ALL);
    await press(/^İş Bankası/);
    expect(waitingCard()).toHaveTextContent('Gördüğünüz mağazaların bu bankada bekleyen kaydı yok.');
    expect(lastEntriesQuery()).toMatchObject({ bankId: 6, page: 0 });
    await press(/^Ziraat/);
    expect(box(KOLTUK_BOX)).not.toBeChecked();
    expect(button(PAY)).toBeDisabled();
  });

  // Ziraat pasife alınınca sona iner; sayfa kendiliğinden başka bankaya geçip seçimi düşürmemeli.
  test('açılışta gösterilen banka, sırası değişse de seçimiyle birlikte kalır', async () => {
    await show();
    await tick(KOLTUK_BOX);
    setupOf([{ ...ZIRAAT, active: false }, IS]);
    await press(PAY);
    expect(button(/^Ziraat Bankası \(pasif\)/)).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('dialog', { name: 'Ziraat Bankası ödemesi' })).toHaveTextContent('1 satış');
  });

  test('hiç banka yokken yönetici eklemeye, diğerleri yöneticisine yönlendirilir', async () => {
    as({ admin: true });
    setupOf([]);
    await show();
    await press('Mağazalar ve yetkiler');
    expect(screen.getByTestId('address')).toHaveTextContent('/gunluk/magazalar');
  });

  test('hiç banka yokken yönetici olmayana düğme çıkmaz', async () => {
    setupOf([]);
    await show();
    expect(screen.getByText(/Yöneticinizden eklemesini isteyin/)).toBeInTheDocument();
    noButton('Mağazalar ve yetkiler');
  });
});

describe('satış seçme', () => {
  test('seçilenlerin toplamı düğmede görünür, hepsi seçilir ve temizlenir', async () => {
    await show();
    expect(button(PAY)).toBeDisabled();
    // Seçince satır eklenip liste kaymasın diye çubuk baştan aynı parçalarla durur.
    expect(button('Seçimi temizle')).toBeDisabled();
    expect(waitingCard()).toHaveTextContent('Kayıt seçilmedi');
    await tick(KOLTUK_BOX);
    expect(button(PAY)).toHaveTextContent('Yatan parayı işle · ₺18.400,10');
    expect(waitingCard()).toHaveTextContent('1 satış seçildi');
    expect(box(ALL)).not.toBeChecked();
    expect(box(ALL).indeterminate).toBe(true);
    await tick(ALL);
    expect(button(PAY)).toHaveTextContent('₺24.600,30');
    expect(box(ALL)).toBeChecked();
    expect(box(ALL).indeterminate).toBe(false);
    await press('Seçimi temizle');
    expect(box(KOLTUK_BOX)).not.toBeChecked();
    expect(button(PAY)).toBeDisabled();
    expect(box(ALL)).toHaveFocus();
  });

  test('yalnızca yönettiği mağazanın satışı seçilir; hepsini seç ötekini katmaz', async () => {
    as({ levels: { 1: 'MANAGE', 2: 'VIEW' } });
    await show();
    expect(screen.queryByRole('checkbox', { name: SEHPA_BOX })).not.toBeInTheDocument();
    expect(waitingCard()).toHaveTextContent('Yalnızca yönettiğiniz mağazaların kayıtlarını seçebilirsiniz.');
    await tick(ALL);
    expect(box(ALL)).toBeChecked();
    expect(button(PAY)).toHaveTextContent('₺18.400,10');
    await press(PAY);
    expect(screen.getByRole('dialog')).toHaveTextContent('1 satış, toplam ₺18.400,10');
  });

  test.each([['VIEW'], ['RECORD']])('%s: seçim ve işleme düğmesi çıkmaz, satışlar okunur', async (level) => {
    as({ levels: { 1: level, 2: level } });
    await show();
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    noButton(PAY);
    expect(waitingCard()).toHaveTextContent('Koltuk takımı');
    expect(waitingCard()).toHaveTextContent('Yatan parayı kaydın mağazasını yöneten kişi işler.');
    noButton('Seçimi temizle');
  });

  test('yönetici devreden alacağı da seçer', async () => {
    as({ admin: true, levels: {} });
    ledgerApi.pending.mockResolvedValue([waiting([KOLTUK, DEVREDEN], 23400.1)]);
    await show();
    await tick('26 Ara, Devreden banka alacağı, ₺5.000,00 seç');
    expect(button(PAY)).toHaveTextContent('₺5.000,00');
  });

  test('arkada yenilenen listede artık olmayan satış seçimden düşer, geri gelince seçili gelmez', async () => {
    await show();
    await tick(ALL);
    ledgerApi.pending.mockResolvedValue([waiting([KOLTUK], 18400.1)]);
    setupOf([ZIRAAT]);
    await focusPage();
    expect(button(PAY)).toHaveTextContent('₺18.400,10');
    ledgerApi.pending.mockResolvedValue(PENDING);
    setupOf([ZIRAAT]);
    await focusPage();
    expect(box(SEHPA_BOX)).not.toBeChecked();
    expect(box(KOLTUK_BOX)).toBeChecked();
  });

  test('satışın adı kendi penceresini, devreden alacağınki alacak penceresini açar', async () => {
    as({ admin: true });
    ledgerApi.pending.mockResolvedValue([waiting([KOLTUK, DEVREDEN], 23400.1)]);
    await show();
    await press(KOLTUK_NAME);
    expect(screen.getByRole('dialog', { name: 'Satışı düzelt' })).toBeInTheDocument();
    await press('Vazgeç');
    await press('26 Ara, Devreden banka alacağı, ₺5.000,00 kaydını aç');
    expect(screen.getByRole('dialog', { name: 'Devreden alacağı düzelt' })).toBeInTheDocument();
  });
});

describe('yatan parayı işleme', () => {
  const pressPay = async () => {
    await show();
    await tick(ALL);
    const answer = later();
    ledgerApi.me.mockReturnValueOnce(answer.promise);
    await press(PAY);
    return answer;
  };
  const ME = { admin: false, hasAccess: true, levels: { 1: 'MANAGE', 2: 'MANAGE' }, today: '2026-12-29' };

  test('önce sunucunun günü sorulur; beklerken her şey kapalıdır, pencere o günle açılır', async () => {
    const answer = await pressPay();
    expect(button('Açılıyor…')).toHaveAttribute('aria-busy', 'true');
    [/^İş Bankası/, KOLTUK_NAME, 'Seçimi temizle', 'Havale geldi', 'Ödeme yap'].forEach((name) =>
      expect(button(name)).toBeDisabled()
    );
    expect(box(ALL)).toBeDisabled();
    expect(box(KOLTUK_BOX)).toBeDisabled();
    await answer.answer(ME);
    expect(screen.getByLabelText('Yattığı gün')).toHaveValue('2026-12-29');
  });

  test('gün alınamazsa pencere açılmaz, seçim kalır', async () => {
    const answer = await pressPay();
    await answer.answer(Promise.reject(new Error('Network Error')));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByText(/Günün tarihi sunucudan alınamadı/)).toBeInTheDocument();
    expect(box(KOLTUK_BOX)).toBeChecked();
  });

  test('işlenince bekleyenler ve ödemeler yenilenir, seçim boşalır', async () => {
    await show();
    await tick(ALL);
    await press(PAY);
    await write('Hesaba geçen tutar (₺)', '24.000');
    ledgerApi.settle.mockResolvedValue({ entry: payout(91), gross: 0, sales: [], cancellable: true });
    ledgerApi.pending.mockResolvedValue([]);
    ledgerApi.entries.mockResolvedValue(pageOf([payout(91, { amount: 24000, commission: 600.3 })]));
    await press('Kaydet');
    expect(ledgerApi.settle.mock.calls[0][0]).toMatchObject({ expectedGross: 24600.3, entryIds: [1, 2] });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(waitingCard()).toHaveTextContent('bu bankada bekleyen kaydı yok');
    expect(payoutsCard()).toHaveTextContent('₺24.000,00');
    noButton(PAY);
    // Pencereyi açan düğme kalktı; odak sayfanın başına düşmesin.
    expect(screen.getByRole('heading', { name: /bekleyen kart parası/ })).toHaveFocus();
  });

  test('işlenince seçilebilir satış kaldıysa odak "Hepsini seç"e geçer', async () => {
    await show();
    await tick(KOLTUK_BOX);
    await act(async () => button(PAY).focus());
    await press(PAY);
    await write('Hesaba geçen tutar (₺)', '18.000');
    ledgerApi.settle.mockResolvedValue({ entry: payout(91), gross: 0, sales: [], cancellable: true });
    ledgerApi.pending.mockResolvedValue([waiting([CARSI_SALE], 6200.2)]);
    await press('Kaydet');
    expect(button(PAY)).toBeDisabled();
    expect(box(ALL)).toHaveFocus();
  });

  test('satış bu arada değiştiyse arkadaki liste yenilenirken pencere sökülmez', async () => {
    await show();
    await tick(ALL);
    await press(PAY);
    const dialog = screen.getByRole('dialog');
    await write('Hesaba geçen tutar (₺)', '18.000');
    ledgerApi.settle.mockRejectedValueOnce(refused('LEDGER_003'));
    ledgerApi.pending.mockResolvedValue([waiting([KOLTUK], 18400.1)]);
    await press('Kaydet');
    expect(screen.getByRole('dialog')).toBe(dialog);
    expect(dialog).toHaveTextContent('1 satış, toplam ₺18.400,10');
    expect(screen.getByLabelText('Hesaba geçen tutar (₺)')).toHaveValue('18.000');
    expect(waitingCard()).not.toHaveTextContent('Orta sehpa');
  });
});

describe('yatan ödemeler', () => {
  const FROM = 'Başlangıç';
  const TO = 'Bitiş';
  // Tarih alandan çıkınca hemen uygulanır.
  const leave = (label) => act(async () => void fireEvent.blur(screen.getByLabelText(label)));

  test('son 30 gün istenir; satış, kesinti ve oranı, iade ve hesaba geçen yazar', async () => {
    ledgerApi.entries.mockResolvedValue(
      pageOf([payout(90), payout(89, { amount: 37000, refundDeducted: 1000 })])
    );
    await show();
    expect(lastEntriesQuery()).toEqual({
      type: 'BANK_SETTLEMENT',
      bankId: 5,
      from: '2026-11-29',
      to: TODAY,
      page: 0,
    });
    const rows = within(payoutsCard()).getAllByRole('row').slice(1);
    const cells = rows.map((row) =>
      within(row)
        .getAllByRole('cell')
        .map(({ textContent }) => textContent)
    );
    expect(cells).toEqual([
      ['28 Ara', '₺38.650,50', '-₺650,50 (%1,68)', '—', '₺38.000,00'],
      ['28 Ara', '₺38.650,50', '-₺650,50 (%1,68)düşülen iade ₺1.000,00', '₺1.000,00', '₺37.000,00'],
    ]);
  });

  test('sayfalanır; banka ya da tarih değişince ilk sayfaya döner', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([payout(90)], 3));
    await show();
    await press('3');
    expect(lastEntriesQuery()).toMatchObject({ bankId: 5, page: 2 });
    ledgerApi.entries.mockClear();
    await write(FROM, '2026-12-01');
    await leave(FROM);
    expect(ledgerApi.entries.mock.calls.map(([query]) => [query.from, query.page])).toEqual([
      ['2026-12-01', 0],
    ]);
    await press('2');
    ledgerApi.entries.mockClear();
    await press(/^İş Bankası/);
    expect(ledgerApi.entries.mock.calls.map(([query]) => [query.bankId, query.page])).toEqual([[6, 0]]);
  });

  test('son sayfadaki tek ödeme geri alınınca var olan sayfaya döner', async () => {
    ledgerApi.entries.mockImplementation(async ({ page }) =>
      page < 2 ? pageOf([payout(90)], 2, page) : pageOf([], 2, page)
    );
    ledgerApi.entries.mockResolvedValueOnce(pageOf([payout(90)], 3));
    await show();
    await press('3');
    expect(lastEntriesQuery()).toMatchObject({ page: 1 });
    expect(within(payoutsCard()).getAllByRole('row')).toHaveLength(2);
  });

  test('geç gelen eski bankanın yanıtı yenisinin yerine geçmez', async () => {
    await show();
    const [slow, fast] = [later(), later()];
    ledgerApi.entries.mockReturnValueOnce(slow.promise).mockReturnValueOnce(fast.promise);
    await press(/^İş Bankası/);
    expect(within(payoutsCard()).getByText('Yenileniyor…')).toBeInTheDocument();
    await press(/^Eski Banka/);
    await fast.answer(pageOf([payout(70, { amount: 777 })]));
    await slow.answer(pageOf([payout(60, { amount: 666 })]));
    expect(payoutsCard()).toHaveTextContent('₺777,00');
    expect(payoutsCard()).not.toHaveTextContent('₺666,00');
  });

  test('yeni bankanın ödemeleri yüklenemezse eskisininkiler altında kalmaz', async () => {
    await show();
    ledgerApi.entries.mockRejectedValueOnce(new Error('Network Error'));
    await press(/^İş Bankası/);
    expect(within(payoutsCard()).getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(within(payoutsCard()).queryByRole('table')).not.toBeInTheDocument();
  });

  test('ters tarih aralığı istenmez, sebebi yazar', async () => {
    await show();
    ledgerApi.entries.mockClear();
    await write(TO, '2026-11-01');
    await leave(TO);
    expect(ledgerApi.entries).not.toHaveBeenCalled();
    expect(payoutsCard()).toHaveTextContent('Başlangıç, bitişten sonra olamaz.');
    expect(within(payoutsCard()).queryByRole('table')).not.toBeInTheDocument();
  });

  test('ödeme yoksa boş metin, yüklenemezse hata görünür ve yeniden denenir', async () => {
    ledgerApi.entries.mockRejectedValueOnce(new Error('Network Error')).mockResolvedValue(pageOf([], 0));
    await show();
    expect(within(payoutsCard()).getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    await act(async () => void fireEvent.click(within(payoutsCard()).getByRole('button', { name: /Dene/ })));
    expect(payoutsCard()).toHaveTextContent(
      'Bu tarihlerde görebildiğiniz bir ödeme yok. İçinde görmediğiniz mağazaların kaydı olan ödemeler ' +
        'burada listelenmez.'
    );
  });

  test('yönetici her şeyi gördüğü için boş metinler kesindir', async () => {
    as({ admin: true });
    ledgerApi.pending.mockResolvedValue([]);
    ledgerApi.entries.mockResolvedValue(pageOf([], 0));
    await show();
    expect(waitingCard()).toHaveTextContent('Bu bankada bekleyen kayıt yok.');
    expect(payoutsCard()).toHaveTextContent('Bu tarihlerde bu bankadan işlenmiş ödeme yok.');
  });

  test('ödeme açılır, geri alınınca satışlar yeniden bekler', async () => {
    ledgerApi.pending.mockResolvedValue([]);
    await show();
    ledgerApi.settlement.mockResolvedValue({
      entry: payout(90),
      gross: 38650.5,
      sales: [KOLTUK],
      cancellable: true,
    });
    await press('28 Ara, ₺38.000,00 ödemesini aç');
    await press('Ödemeyi geri al');
    await write('Geri alma sebebi', 'Yanlış tutar');
    ledgerApi.cancelSettlement.mockResolvedValue({ entry: payout(90), sales: [KOLTUK], cancellable: false });
    ledgerApi.pending.mockResolvedValue(PENDING);
    ledgerApi.entries.mockResolvedValue(pageOf([], 0));
    await press('Ödemeyi geri al');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(waitingCard()).toHaveTextContent('Koltuk takımı');
    expect(payoutsCard()).toHaveTextContent('görebildiğiniz bir ödeme yok');
  });
});

describe('havale, ödeme ve virman', () => {
  const dialog = () => screen.getByRole('dialog');
  const radio = (name) => screen.getByRole('radio', { name });

  test('havalede ne için olduğu sorulur; satış havale ve seçili bankayla açılır', async () => {
    await show();
    await press(/^İş Bankası/);
    await press('Havale geldi');
    expect(screen.getByRole('dialog', { name: 'Havale geldi' })).toHaveTextContent(
      'İş Bankası hesabına gelen para ne için?'
    );
    await press(/^Satış/);
    expect(screen.getByRole('dialog', { name: 'Satış ekle' })).toBeInTheDocument();
    expect(radio('Havale')).toBeChecked();
    expect(radio('İş Bankası')).toBeChecked();
  });

  test.each([
    ['Havale geldi', /^Tahsilat/, 'Tahsilat ekle'],
    ['Havale geldi', /^Diğer/, 'Hesaba gelen para'],
    ['Ödeme yap', /^Gider/, 'Gider ekle'],
    ['Ödeme yap', /^Diğer/, 'Hesaptan ödeme'],
  ])('%s → %s kendi penceresini açar, sayfada tek pencere kalır', async (opener, kind, title) => {
    await show();
    await press(opener);
    await press(kind);
    expect(screen.getAllByRole('dialog')).toEqual([screen.getByRole('dialog', { name: title })]);
  });

  test('gider bankadan ödenen ve seçili bankayla açılır', async () => {
    await show();
    await press('Ödeme yap');
    await press(/^Gider/);
    expect(radio('Bankadan ödenen')).toBeChecked();
    expect(radio('Ziraat Bankası')).toBeChecked();
  });

  // İkinci pencereyi açan düğme ilk pencereyle kalkar; odak sayfanın başına düşerdi.
  test('ikinci pencere kapanınca odak sayfadaki düğmeye döner', async () => {
    await show();
    await act(async () => button('Havale geldi').focus());
    await press('Havale geldi');
    await act(async () => button(/^Diğer/).focus());
    await press(/^Diğer/);
    expect(screen.getByLabelText('Tutar (₺)')).toHaveFocus();
    fireEvent.keyDown(dialog(), { key: 'Escape' });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(button('Havale geldi')).toHaveFocus();
  });

  test('pasif banka yeni kayıtta seçili gelmez', async () => {
    await show();
    await press(/^Eski Banka/);
    await press('Havale geldi');
    await press(/^Diğer/);
    expect(
      within(dialog())
        .getAllByRole('radio')
        .filter(({ checked }) => checked)
    ).toEqual([]);
  });

  test('yönetici olmayana virman çıkmaz', async () => {
    await show();
    noButton('Virman');
  });

  test('yönetici virmanı seçili bankadan açar; kayıttan sonra bakiyeler yenilenir', async () => {
    as({ admin: true });
    setupOf([{ ...ZIRAAT, openingBalance: 0, openingDate: '2026-12-01' }, IS]);
    await show();
    await press('Virman');
    expect(screen.getByLabelText('Hangi bankadan')).toHaveValue('5');
    expect(screen.getByLabelText('Hangi bankaya')).toHaveValue('6');
    await write('Tutar (₺)', '5.000');
    ledgerApi.createEntry.mockImplementation(async (body) => ({ ...body, id: 70 }));
    ledgerApi.bankMovements.mockResolvedValue(movementsOf([], { balance: -5000 }));
    await press('Kaydet');
    expect(region('Bankalar')).toHaveTextContent(
      'Kayıtlara göre bakiye Başlangıç + giren − çıkan -₺5.000,00'
    );
  });

  test('iki etkin banka yoksa virman kapalıdır, sebebi yazar', async () => {
    as({ admin: true });
    setupOf([ZIRAAT, ESKI]);
    await show();
    expect(button('Virman')).toBeDisabled();
    expect(screen.getByText('Virman için en az iki etkin banka gerekir.')).toBeInTheDocument();
  });

  test('yalnızca gören kişiye düğme çıkmaz, sebebi yazar', async () => {
    as({ levels: { 1: 'VIEW', 2: 'VIEW' } });
    ledgerApi.setup.mockResolvedValue({
      branches: [{ ...store(1, 'Merkez'), level: 'VIEW' }],
      banks: [ZIRAAT],
      categories: [],
    });
    await show();
    noButton('Havale geldi');
    noButton('Ödeme yap');
    expect(screen.getByText(/“Kayıt girer” yetkisi gerekir/)).toBeInTheDocument();
  });

  test('kasaların günü kapalıyken de girilir; hesap hareketinin kasayla ilgisi yoktur', async () => {
    as({ levels: { 1: 'RECORD' } });
    ledgerApi.setup.mockResolvedValue({
      branches: [{ ...store(1, 'Merkez'), level: 'RECORD' }],
      banks: [ZIRAAT],
      categories: [],
    });
    ledgerApi.day.mockResolvedValue({ registers: [{ registerId: 10, locked: true }] });
    await show();
    expect(screen.queryByText(/kasaları kapandı/)).not.toBeInTheDocument();
    await press('Ödeme yap');
    await press(/^Gider/);
    expect(within(screen.getByRole('dialog')).queryByLabelText(/mağaza ve kasa/i)).not.toBeInTheDocument();
  });
});

describe('hesap hareketleri', () => {
  const moves = () => region(/hesap hareketleri/);
  const tab = (name) => screen.getByRole('tab', { name });
  const openTab = () => act(async () => void fireEvent.click(tab('Hesap hareketleri')));
  const BORC = entry(31, 'EXPENSE', {
    method: 'TRANSFER',
    amount: 3000,
    description: 'Aralık kirası',
    categoryName: 'Kira',
  });
  const HAVALE = entry(30, 'SALE', { method: 'TRANSFER', amount: 5000.1, description: 'Masa' });
  const CONTENT = [
    { entry: HAVALE, direction: 'IN' },
    { entry: BORC, direction: 'OUT' },
  ];
  const lastQuery = () => ledgerApi.bankMovements.mock.calls.at(-1);

  test('açılınca bu ay istenir; girenler artı ve yeşil, çıkanlar eksi ve kırmızıdır', async () => {
    ledgerApi.bankMovements.mockResolvedValue(movementsOf(CONTENT, { in: 5000.1, out: 3000.2 }));
    await show();
    await openTab();
    expect(lastQuery()).toEqual([5, { from: '2026-12-01', to: TODAY, page: 0 }]);
    const [incoming, outgoing] = [/Masa/, /Aralık kirası/].map(button);
    expect(incoming).toHaveTextContent('Giren +₺5.000,10');
    expect(outgoing).toHaveTextContent('Çıkan -₺3.000,00');
    expect(within(incoming).getByText(/₺5\.000,10/)).toHaveClass('gunluk-in');
    expect(within(outgoing).getByText(/₺3\.000,00/)).toHaveClass('gunluk-out');
    expect(within(moves()).getByRole('list', { name: 'Dönemin toplamı' })).toHaveTextContent(
      'Giren +₺5.000,10Çıkan -₺3.000,20Fark +₺1.999,90'
    );
  });

  test('satır kendi penceresini açar', async () => {
    ledgerApi.bankMovements.mockResolvedValue(movementsOf(CONTENT));
    await show();
    await openTab();
    await press(/Aralık kirası/);
    expect(screen.getByRole('dialog', { name: 'Gideri düzelt' })).toBeInTheDocument();
  });

  test('sayfalanır; dönem ya da banka değişince ilk sayfaya döner', async () => {
    ledgerApi.bankMovements.mockResolvedValue(movementsOf(CONTENT, {}, 3));
    await show();
    await openTab();
    await press('3');
    expect(lastQuery()[1].page).toBe(2);
    await press('Geçen ay');
    expect(lastQuery()).toEqual([5, { from: '2026-11-01', to: '2026-11-30', page: 0 }]);
    await press('2');
    await press(/^İş Bankası/);
    expect(lastQuery()).toEqual([6, { from: '2026-11-01', to: '2026-11-30', page: 0 }]);
  });

  test('boş dönem ile yüklenemeyen dönem ayrıdır', async () => {
    await show();
    ledgerApi.bankMovements.mockRejectedValueOnce(new Error('Network Error'));
    await openTab();
    expect(within(moves()).getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    await act(async () => void fireEvent.click(within(moves()).getByRole('button', { name: /Dene/ })));
    expect(moves()).toHaveTextContent('Bu tarihlerde bu hesapta görebildiğiniz bir hareket yok.');
  });

  test('sekmeler ok tuşuyla gezilir, yalnızca açık sekme sekme sırasındadır', async () => {
    await show();
    expect(tab('Hesap hareketleri')).toHaveAttribute('tabindex', '-1');
    await act(async () => tab('Bekleyen kart parası').focus());
    await act(async () => void fireEvent.keyDown(tab('Bekleyen kart parası'), { key: 'ArrowRight' }));
    expect(tab('Hesap hareketleri')).toHaveFocus();
    expect(tab('Hesap hareketleri')).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tabpanel', { name: 'Hesap hareketleri' })).toContainElement(moves());
  });

  test('sekme değişince satış seçimi kaybolmaz', async () => {
    await show();
    await tick(KOLTUK_BOX);
    await openTab();
    await act(async () => void fireEvent.click(tab('Bekleyen kart parası')));
    expect(box(KOLTUK_BOX)).toBeChecked();
  });
});

describe('bekleyenler yüklenemezse', () => {
  test('ilk yükleme hatası sıfır bekleyen sanılmaz', async () => {
    ledgerApi.pending.mockRejectedValueOnce(new Error('Network Error'));
    await show();
    expect(screen.queryByText('₺0,00')).not.toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    await press(/Tekrar Dene/);
    expect(waitingCard()).toHaveTextContent('Koltuk takımı');
  });

  test('yenileme hatasında eldeki liste kalır, güncel olmadığı söylenir', async () => {
    await show();
    ledgerApi.pending.mockRejectedValueOnce(new Error('Network Error'));
    setupOf([ZIRAAT]);
    await focusPage();
    expect(waitingCard()).toHaveTextContent('Koltuk takımı');
    expect(screen.getByText(/Rakamlar yenilenemedi, güncel olmayabilir/)).toBeInTheDocument();
    await press('Yeniden dene');
    expect(screen.queryByText(/Rakamlar yenilenemedi/)).not.toBeInTheDocument();
  });
});
