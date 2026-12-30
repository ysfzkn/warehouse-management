import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation, useNavigate } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import '../EntriesPage'; // lazy sayfanın ilk derlenmesi ilk testin bekleme süresine girmesin
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

jest.mock('../DayPage', () => ({ __esModule: true, default: () => <h1>Bugün</h1> }));

const TODAY = '2026-12-28';
const store = (id, name) => ({
  id,
  name,
  active: true,
  level: 'MANAGE',
  registers: [{ id: id * 10 + 1, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
});
const ZIRAAT = { bankId: 5, bankName: 'Ziraat Bankası' };
const entry = (id, type, extra) => ({
  id,
  type,
  method: null,
  date: '2026-12-20',
  createdAt: '2026-12-20T14:40:30.5',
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
  settlementId: null,
  commission: 0,
  refundDeducted: 0,
  createdBy: 'ayse',
  cancelledAt: null,
  cancelledBy: null,
  cancelReason: null,
  editable: true,
  lockReason: null,
  version: 3,
  ...extra,
});
const NO_STORE = { branchId: null, branchName: null, registerId: null, registerName: null };
const SALE = entry(1, 'SALE', { method: 'CARD', ...ZIRAAT, amount: 14900, description: 'Köşe koltuk' });
const RENT = entry(2, 'EXPENSE', {
  method: 'CASH',
  amount: 640,
  categoryId: 8,
  categoryName: 'Yemek',
  description: 'Kahvaltı',
});
const PAYOUT = entry(3, 'BANK_SETTLEMENT', { ...ZIRAAT, ...NO_STORE, amount: 24108, commission: 492 });
const TOTALS = {
  sales: 99000,
  cashSales: 0,
  cardSales: 99000,
  transferSales: 0,
  expenses: 1132,
  commission: 492,
  net: 97868,
  settled: 24108,
};
const pageOf = (
  content,
  { totalPages = 1, totalElements = content.length, page = 0, totals = TOTALS } = {}
) => ({
  content,
  page,
  totalPages,
  totalElements,
  metadata: { totals },
});

const as = (me) =>
  ledgerApi.me.mockResolvedValue({
    admin: false,
    hasAccess: true,
    levels: { 1: 'MANAGE', 2: 'MANAGE' },
    today: TODAY,
    ...me,
  });
let navigate;
function Address() {
  navigate = useNavigate();
  const { pathname, search } = useLocation();
  return <p data-testid="address">{pathname + search}</p>;
}
const PATH = '/gunluk/hareketler';
const show = async (query = '') => {
  render(
    <MemoryRouter initialEntries={['/gunluk/yok-boyle', PATH + query]} initialIndex={1}>
      <AdminToastProvider>
        <GunlukLayout />
      </AdminToastProvider>
      <Address />
    </MemoryRouter>
  );
  await screen.findByRole('heading', { level: 1, name: 'Tüm hareketler' }, { timeout: 4000 });
  await waitFor(() => expect(screen.queryByText(/^(Yükleniyor|Yenileniyor)…$/)).not.toBeInTheDocument());
};
const address = () => decodeURIComponent(screen.getByTestId('address').textContent);
const goBack = () => act(async () => navigate(-1));
const button = (name) => screen.getByRole('button', { name });
const press = (name) => act(async () => void fireEvent.click(button(name)));
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => act(async () => void fireEvent.change(field(label), { target: { value } }));
const rows = () => within(screen.getByRole('table')).getAllByRole('row').slice(1);
const cells = (row) =>
  within(row)
    .getAllByRole('cell')
    .map(({ textContent }) => textContent);
const queries = () => ledgerApi.entries.mock.calls.map(([query]) => query);
const lastQuery = () => queries().at(-1);
const later = () => {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, answer: (value) => act(async () => resolve(value)) };
};
const LOST = new Error('Network Error');
const SALE_ROW = '20 Ara, Satış, Köşe koltuk, ₺14.900,00 kaydını aç';
const RENT_ROW = '20 Ara, Gider · Yemek, Kahvaltı, -₺640,00 kaydını aç';

const scrollIntoView = jest.fn();

beforeEach(() => {
  Element.prototype.scrollIntoView = scrollIntoView; // jsdom'da yoktur.
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  [
    'me',
    'setup',
    'entries',
    'creators',
    'day',
    'updateEntry',
    'cancelEntry',
    'entryHistory',
    'settlement',
    'checkEntries',
  ].forEach((name) => jest.spyOn(ledgerApi, name).mockResolvedValue([]));
  as();
  ledgerApi.setup.mockResolvedValue({
    branches: [store(1, 'Merkez'), store(2, 'Çarşı')],
    banks: [{ id: 5, name: 'Ziraat Bankası', active: true }],
    categories: [{ id: 8, name: 'Yemek', active: true }],
  });
  ledgerApi.creators.mockResolvedValue(['ayse', 'mehmet']);
  ledgerApi.entries.mockResolvedValue(pageOf([SALE, RENT, PAYOUT]));
});

describe('liste', () => {
  test('her hareket gün, tür, açıklama, ödeme, mağaza, giren ve tutarıyla okunur', async () => {
    await show();
    const read = rows().map(cells);
    // Üçüncü hücrede dar ekranda görünen özet de vardır.
    expect(read.map((row) => row.filter((_, index) => index !== 2))).toEqual([
      ['20 Ara 14:40', 'Satış', 'Kredi kartı, Ziraat Bankası', 'Merkez', 'ayse', '₺14.900,00'],
      ['20 Ara 14:40', 'Gider · Yemek', 'Nakit, Ana Kasa', 'Merkez', 'ayse', '-₺640,00'],
      ['20 Ara 14:40', 'Bankadan yatan', 'Ziraat Bankası', '—', 'ayse', '₺24.108,00'],
    ]);
    expect(read[0][2]).toMatch(/^Köşe koltuk Bankada bekliyor/);
    expect(read[1][2]).toMatch(/Gider · Yemek · Nakit, Ana Kasa · Merkez · ayse$/);
    expect(read[2][2]).toMatch(/^Ziraat Bankası kart ödemesi/);
  });

  test('kasa hareketlerinin yeri ve açıklaması okunur', async () => {
    ledgerApi.entries.mockResolvedValue(
      pageOf([
        entry(4, 'REGISTER_TRANSFER', {
          counterRegisterId: 21,
          counterRegisterName: 'Ana Kasa',
          description: 'Bozuk para',
        }),
        entry(5, 'COUNT_SHORTAGE'),
        entry(6, 'CASH_IN', { description: 'Para üstü' }),
      ])
    );
    await show();
    const read = rows().map(cells);
    expect(read[0][2]).toMatch(/^Merkez, Ana Kasa → Çarşı, Ana Kasa Bozuk para/);
    expect(read[0][3]).toBe('—');
    expect(read[1].slice(1, 4)).toEqual([
      'Kasa farkı, eksik',
      expect.stringMatching(/^Kasa farkı/),
      'Ana Kasa',
    ]);
    expect(read[2].slice(1, 4)).toEqual([
      'Kasaya para koyma',
      expect.stringMatching(/^Para üstü/),
      'Ana Kasa',
    ]);
  });

  test('toplamlar sunucudan, filtrenin tamamı içindir; sayfadan toplanmaz', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([SALE], { totalPages: 3, totalElements: 47 }));
    await show();
    const totals = screen.getByRole('list', { name: 'Filtrenin toplamı' });
    [
      '47 hareket',
      'Satış ₺99.000,00',
      'Gider -₺1.132,00 (₺492,00 banka kesintisi dahil)',
      'Bankadan yatan ₺24.108,00',
    ].forEach((text) => expect(totals).toHaveTextContent(text));
  });

  test('iptal edilenler istenince üstü çizili ve "İptal" etiketiyle çıkar, toplama girmediği yazar', async () => {
    await show();
    expect(screen.queryByText(/toplamlara girmez/)).not.toBeInTheDocument();
    ledgerApi.entries.mockResolvedValue(
      pageOf([SALE, { ...SALE, id: 9, cancelledAt: `${TODAY}T11:00:00`, editable: false }])
    );
    await act(async () => void fireEvent.click(field('İptal edilenleri göster')));
    expect(lastQuery()).toEqual({ includeCancelled: true, page: 0 });
    expect(address()).toBe(`${PATH}?includeCancelled=true`);
    const [valid, cancelled] = rows();
    expect(within(valid).queryByText('İptal')).not.toBeInTheDocument();
    expect(within(cancelled).getByText('İptal')).toBeInTheDocument();
    // Toplama girmeyen tutar satış renginde görünmesin.
    expect(within(valid).getAllByRole('cell').at(-1)).toHaveClass('gunluk-sale');
    expect(within(cancelled).getAllByRole('cell').at(-1)).not.toHaveClass('gunluk-sale');
    expect(within(cancelled).getByText('Köşe koltuk', { selector: 's' })).toBeInTheDocument();
    expect(within(cancelled).getByText('₺14.900,00', { selector: 's' })).toBeInTheDocument();
    // İptal edilen kart satışı bankada beklemez.
    expect(within(cancelled).queryByText('Bankada bekliyor')).not.toBeInTheDocument();
    expect(
      within(cancelled).getByRole('button', { name: /₺14\.900,00, iptal edildi, kaydını aç$/ })
    ).toBeInTheDocument();
    expect(screen.getByText('2 hareket (iptaller dahil)')).toBeInTheDocument();
    expect(screen.getByText('İptal edilen hareketler toplamlara girmez.')).toBeInTheDocument();
  });

  test('mağaza seçiliyken banka ödemelerinin neden olmadığı yazar', async () => {
    await show('?branchId=1');
    expect(
      screen.getByText(/mağaza ya da kasa seçiliyken listede ve toplamlarda yer almaz/)
    ).toBeInTheDocument();
  });
});

describe('adres çubuğu', () => {
  test('bütün süzgeçler sunucuya doğru adla gider, id ve tutarlar sayıdır', async () => {
    const query =
      '?from=2026-12-01&to=2026-12-20&branchId=1&registerId=11&type=EXPENSE&method=CASH&bankId=5' +
      '&categoryId=8&createdBy=mehmet&q=kahve&includeCancelled=true&page=2';
    ledgerApi.entries.mockResolvedValue(pageOf([RENT], { totalPages: 3 }));
    await show(query);
    expect(queries()).toEqual([
      {
        from: '2026-12-01',
        to: '2026-12-20',
        branchId: 1,
        registerId: 11,
        type: 'EXPENSE',
        method: 'CASH',
        bankId: 5,
        categoryId: 8,
        createdBy: 'mehmet',
        q: 'kahve',
        includeCancelled: true,
        page: 2,
      },
    ]);
    expect(field('Mağaza')).toHaveValue('1');
    expect(field('Ara')).toHaveValue('kahve');
    expect(field('Bitiş')).toHaveValue('2026-12-20');
  });

  test('kötü değerler hata vermeden yok sayılır', async () => {
    await show('?type=GIFT&branchId=99&bankId=abc&from=2026-02-31&page=-1');
    expect(queries()).toEqual([{ page: 0 }]);
    expect(rows()).toHaveLength(3);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  test('süzgeç değişince ilk sayfaya döner; geri tuşu önceki süzgeç ve sayfayı getirir', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([SALE], { totalPages: 3 }));
    await show();
    await press('3');
    expect(address()).toBe(`${PATH}?page=2`);
    ledgerApi.entries.mockClear();
    await write('Tür', 'SALE');
    expect(queries()).toEqual([{ type: 'SALE', page: 0 }]);
    expect(address()).toBe(`${PATH}?type=SALE`);
    await goBack();
    expect(lastQuery()).toEqual({ page: 2 });
    expect(field('Tür')).toHaveValue('');
  });

  test('sayfa değişince süzgeçler kalır', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([SALE], { totalPages: 3 }));
    await show('?type=SALE');
    await press('2');
    expect(address()).toBe(`${PATH}?type=SALE&page=1`);
    expect(lastQuery()).toEqual({ type: 'SALE', page: 1 });
  });

  test('arama geçmişe adım eklemez: tek geri, sayfadan çıkarır', async () => {
    await show();
    await write('Ara', 'koltuk');
    await waitFor(() => expect(address()).toBe(`${PATH}?q=koltuk`));
    await waitFor(() => expect(lastQuery()).toEqual({ q: 'koltuk', page: 0 }));
    await goBack();
    expect(address()).not.toContain(PATH);
  });

  // Telefonda sayfa düğmeleri listenin sonundadır; yeni sayfa baştan okunur.
  test('sayfa değişince sonuçların başına kayılır, süzgeç değişince kayılmaz', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([SALE], { totalPages: 3 }));
    await show();
    await write('Tür', 'SALE');
    expect(scrollIntoView).not.toHaveBeenCalled();
    await press('2');
    expect(scrollIntoView.mock.instances).toEqual([screen.getByRole('region', { name: 'Hareketler' })]);
  });

  test('tarih yazmak geçmişe tek adım ekler, ara tarih istenmez', async () => {
    await show('?from=2026-12-10&to=2026-12-28');
    ledgerApi.entries.mockClear();
    await write('Bitiş', '2026-12-01');
    await write('Bitiş', '2026-12-15');
    await waitFor(() => expect(address()).toBe(`${PATH}?from=2026-12-10&to=2026-12-15`));
    await waitFor(() => expect(queries()).toEqual([{ from: '2026-12-10', to: '2026-12-15', page: 0 }]));
    await goBack();
    expect(address()).toBe(`${PATH}?from=2026-12-10&to=2026-12-28`);
  });

  test('mağaza değişince başka mağazanın kasası adreste de kalmaz', async () => {
    await show('?branchId=1&registerId=11&type=SALE');
    await write('Mağaza', '2');
    expect(address()).toBe(`${PATH}?branchId=2&type=SALE`);
    expect(lastQuery()).toEqual({ branchId: 2, type: 'SALE', page: 0 });
  });

  test('Temizle mağazayı da kaldırır', async () => {
    await show('?branchId=1&type=SALE');
    await press('Temizle');
    expect(address()).toBe(PATH);
    expect(field('Mağaza')).toHaveValue('');
    expect(lastQuery()).toEqual({ page: 0 });
  });

  test('ters aralık istenmez, sebebi yazar', async () => {
    await show('?from=2026-12-20&to=2026-12-01');
    // Kişi listesi de sayfayla birlikte istenir; o istendiyse hareketlerin istenmesi de geçmiştir.
    await waitFor(() => expect(ledgerApi.creators).toHaveBeenCalled());
    expect(ledgerApi.entries).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('Başlangıç, bitişten sonra olamaz.');
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  test('olmayan sayfa, var olan son sayfaya döner', async () => {
    ledgerApi.entries.mockImplementation(async ({ page }) =>
      pageOf(page < 2 ? [SALE] : [], { totalPages: 2, totalElements: 21, page })
    );
    await show('?page=7');
    await waitFor(() => expect(address()).toBe(`${PATH}?page=1`));
    // Düzeltme geçmişe adım eklemez; yoksa geri tuşu olmayan sayfaya dönüp takılırdı.
    await goBack();
    expect(address()).not.toContain(PATH);
  });

  test('olmayan sayfa düzelince o sayfanın satırları görünür', async () => {
    ledgerApi.entries.mockImplementation(async ({ page }) =>
      pageOf(page < 2 ? [SALE] : [], { totalPages: 2, totalElements: 21, page })
    );
    await show('?page=7');
    await waitFor(() => expect(rows()).toHaveLength(1));
  });
});

describe('boş, hata ve geç yanıt', () => {
  test('mağaza seçiliyken banka ödemesi aranırsa neden boş olduğu yazar', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([], { totalPages: 0 }));
    await show('?branchId=1&type=BANK_SETTLEMENT');
    expect(screen.getByText('Bu filtrelere uyan hareket yok')).toBeInTheDocument();
    expect(screen.getByText(/Banka ödemeleri mağazalara bölünmez/)).toBeInTheDocument();
  });

  test('süzgeç değişince kaç hareket bulunduğu sesli okunur', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([SALE], { totalElements: 47 }));
    await show();
    const status = screen.getByText('47 hareket listelendi.');
    expect(status).toHaveAttribute('role', 'status');
    const slow = later();
    ledgerApi.entries.mockReturnValueOnce(slow.promise);
    await write('Tür', 'SALE');
    expect(status).toBeEmptyDOMElement();
    await slow.answer(pageOf([SALE]));
    expect(status).toHaveTextContent('1 hareket listelendi.');
  });

  test('süzgeçle sonuç yoksa süzgeci, hiç hareket yoksa nereden girileceğini söyler', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([], { totalPages: 0 }));
    await show();
    expect(screen.getByText('Henüz hareket yok')).toBeInTheDocument();
    await write('Tür', 'SALE');
    expect(screen.getByText('Bu filtrelere uyan hareket yok')).toBeInTheDocument();
    expect(screen.queryByText('Henüz hareket yok')).not.toBeInTheDocument();
  });

  test('yüklenemezse boş sanılmaz, filtreler durur ve yeniden denenir', async () => {
    ledgerApi.entries.mockRejectedValueOnce(LOST);
    await show('?type=SALE');
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(screen.queryByText(/hareket yok/)).not.toBeInTheDocument();
    expect(field('Tür')).toHaveValue('SALE');
    await press(/Tekrar Dene/);
    expect(rows()).toHaveLength(3);
    expect(lastQuery()).toEqual({ type: 'SALE', page: 0 });
  });

  test('yeni süzgeç yüklenemezse eskisinin satırları altında kalmaz', async () => {
    await show();
    ledgerApi.entries.mockRejectedValueOnce(LOST);
    await write('Tür', 'SALE');
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  test('geç gelen eski yanıt yenisinin yerine geçmez', async () => {
    await show();
    const [slow, fast] = [later(), later()];
    ledgerApi.entries.mockReturnValueOnce(slow.promise).mockReturnValueOnce(fast.promise);
    await write('Tür', 'SALE');
    await write('Tür', 'EXPENSE');
    await fast.answer(pageOf([RENT]));
    await slow.answer(pageOf([SALE]));
    expect(rows()).toHaveLength(1);
    expect(button(RENT_ROW)).toBeInTheDocument();
  });

  test('kişi listesi yüklenemese de hareketler görünür', async () => {
    ledgerApi.creators.mockRejectedValue(LOST);
    await show();
    expect(rows()).toHaveLength(3);
    expect(screen.getByText(/Kişi listesi yüklenemedi/)).toBeInTheDocument();
  });
});

describe('kayıt pencereleri', () => {
  test('eski kaydı düzeltmek onu bugüne taşımaz; liste ekrandaki süzgeçle yenilenir', async () => {
    await show('?type=SALE');
    await press(SALE_ROW);
    expect(screen.getByRole('dialog', { name: 'Satışı düzelt' })).toBeInTheDocument();
    ledgerApi.updateEntry.mockResolvedValue(SALE);
    ledgerApi.entries.mockClear();
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      1,
      expect.objectContaining({ date: '2026-12-20', version: 3 })
    );
    expect(queries()).toEqual([{ type: 'SALE', page: 0 }]);
  });

  test('iptalden sonra satır kalkar, odak sayfanın başına düşmez', async () => {
    await show();
    button(SALE_ROW).focus();
    await press(SALE_ROW);
    await press('Kaydı iptal et');
    await write('İptal sebebi', 'Yanlış');
    ledgerApi.cancelEntry.mockResolvedValue(SALE);
    ledgerApi.entries.mockResolvedValue(pageOf([RENT]));
    await press('İptal et');
    expect(rows()).toHaveLength(1);
    expect(screen.getByRole('heading', { level: 1 })).toHaveFocus();
  });

  test('banka ödemesi kendi penceresinde açılır', async () => {
    ledgerApi.settlement.mockResolvedValue({ entry: PAYOUT, gross: 24600, sales: [], cancellable: true });
    await show();
    await press(/Bankadan yatan/);
    expect(screen.getByRole('dialog', { name: 'Ziraat Bankası ödemesi' })).toHaveTextContent('₺24.600,00');
  });

  test('düzeltilemeyen kayıt yalnızca okunur, sebebi yazar', async () => {
    as({ levels: { 1: 'VIEW', 2: 'VIEW' } });
    ledgerApi.entries.mockResolvedValue(
      pageOf([{ ...SALE, editable: false, lockReason: 'Bu mağazada yalnızca görme yetkiniz var.' }])
    );
    await show();
    await press(SALE_ROW);
    const dialog = screen.getByRole('dialog', { name: 'Satış kaydı' });
    expect(dialog).toHaveTextContent('Bu mağazada yalnızca görme yetkiniz var.');
    expect(within(dialog).queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
  });
});

test('tek mağaza gören kişiye mağaza seçimi çıkmaz', async () => {
  ledgerApi.setup.mockResolvedValue({ branches: [store(1, 'Merkez')], banks: [], categories: [] });
  await show();
  expect(screen.queryByLabelText('Mağaza')).not.toBeInTheDocument();
});

describe('kontrol işareti', () => {
  test('satırın kutusu işaretlenir, kayıt açılmaz ve liste yerinde kalır', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([{ ...SALE, checkable: true }, RENT]));
    await show('?unchecked=true');
    expect(queries()).toEqual([{ unchecked: true, page: 0 }]);
    expect(field('Yalnızca kontrol edilmemişler')).toBeChecked();
    ledgerApi.checkEntries.mockResolvedValue({
      updated: [{ ...SALE, checkedAt: `${TODAY}T18:00:00`, checkedBy: 'ayse' }],
      skipped: [],
    });
    const box = () =>
      screen.getByRole('checkbox', { name: '20 Ara, Köşe koltuk, ₺14.900,00, kontrol edildi' });
    await act(async () => void fireEvent.click(box()));
    expect(ledgerApi.checkEntries).toHaveBeenCalledWith({ checked: true, entries: [{ id: 1, version: 3 }] });
    expect(box()).toBeChecked();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(rows()).toHaveLength(2);
  });

  test('kutu ya da işaret yoksa sütunu da çizilmez, işaret varsa çizilir', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([SALE, RENT]));
    await show();
    expect(screen.queryByRole('columnheader', { name: 'Kontrol' })).not.toBeInTheDocument();
    expect(cells(rows()[0])).toHaveLength(7);
  });

  test('işaretleyemeyen kişi yapılmış işareti sütununda görür', async () => {
    const checked = { ...SALE, checkedAt: `${TODAY}T18:00:00`, checkedBy: 'mehmet' };
    ledgerApi.entries.mockResolvedValue(pageOf([checked, RENT]));
    await show();
    expect(screen.getByRole('columnheader', { name: 'Kontrol' })).toBeInTheDocument();
    expect(cells(rows()[0])[0]).toBe('mehmet kontrol etti, 28.12.2026 18:00');
    expect(cells(rows()[1])).toHaveLength(8);
  });
});

test('kesintisi girilmiş kart satışının neti, taksitlinin müşterisi yazar', async () => {
  ledgerApi.entries.mockResolvedValue(
    pageOf([
      { ...SALE, amount: 10000, expectedCommission: 200 },
      entry(8, 'SALE', { method: 'INSTALMENT', customerName: 'Ali Kaya', description: 'Yatak' }),
    ])
  );
  await show();
  expect(rows()[0]).toHaveTextContent('Kesinti ₺200,00 · Net ₺9.800,00');
  expect(cells(rows()[1]).slice(1, 4)).toEqual([
    'Satış',
    expect.stringMatching(/^Ali Kaya Yatak/),
    'Taksitli',
  ]);
});
