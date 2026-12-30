import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import '../ExpensesPage'; // lazy sayfanın ilk derlenmesi ilk testin bekleme süresine girmesin
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const store = (id, name, level = 'MANAGE', registers) => ({
  id,
  name,
  active: true,
  level,
  registers: registers ?? [{ id: id * 10 + 1, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
});
const expense = (id, extra) => ({
  id,
  type: 'EXPENSE',
  method: 'CASH',
  date: '2026-12-26',
  createdAt: '2026-12-26T16:00:00',
  amount: 2200,
  branchId: 1,
  branchName: 'Merkez',
  registerId: 11,
  registerName: 'Ana Kasa',
  counterRegisterId: null,
  bankId: null,
  bankName: null,
  categoryId: 8,
  categoryName: 'Nakliye',
  description: 'Müşteri teslimatı',
  settled: false,
  commission: 0,
  refundDeducted: 0,
  createdBy: 'ayse',
  cancelledAt: null,
  editable: true,
  lockReason: null,
  version: 2,
  ...extra,
});
const SUMMARY = {
  total: 40000,
  lines: [
    { categoryId: 7, name: 'Kira', amount: 35000 },
    { categoryId: 8, name: 'Nakliye', amount: 4990 },
    { categoryId: null, name: 'Banka kesintisi', amount: 10 },
  ],
};
const NOTHING = { total: 0, lines: [] };
const pageOf = (content, { totalPages = 1, totalElements = content.length } = {}) => ({
  content,
  totalPages,
  totalElements,
  metadata: { totals: {} },
});
const locked = (...ids) => ({
  registers: ids.map((registerId) => ({ registerId, locked: true, balance: 0 })),
});

const me = (extra) => ({ admin: false, hasAccess: true, levels: { 1: 'MANAGE' }, today: TODAY, ...extra });
const as = (extra) => ledgerApi.me.mockResolvedValue(me(extra));
const setupOf = (branches) =>
  ledgerApi.setup.mockResolvedValue({
    branches,
    banks: [],
    categories: [{ id: 8, name: 'Nakliye', active: true }],
  });
const Address = () => <p data-testid="address">{useLocation().search}</p>;
const show = async (query = '') => {
  render(
    <MemoryRouter initialEntries={[`/gunluk/giderler${query}`]}>
      <AdminToastProvider>
        <GunlukLayout />
      </AdminToastProvider>
      <Address />
    </MemoryRouter>
  );
  await screen.findByRole('heading', { level: 1 }, { timeout: 4000 });
  await waitFor(() => expect(screen.queryByText(/^(Yükleniyor|Yenileniyor)…$/)).not.toBeInTheDocument());
};
const heading = () => screen.getByRole('heading', { level: 1 }).textContent;
const region = (name) => screen.getByRole('region', { name });
const button = (name) => screen.getByRole('button', { name });
const noButton = (name) => expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
const press = (name) => act(async () => void fireEvent.click(button(name)));
const write = async (label, value) => {
  const field = screen.getByLabelText(label);
  await act(async () => void fireEvent.change(field, { target: { value } }));
  // Tarih alandan çıkınca hemen uygulanır.
  if (field.type === 'date') await act(async () => void fireEvent.blur(field));
};
const lastOf = (name) => ledgerApi[name].mock.calls.at(-1)[0];
const LOST = new Error('Network Error');
const MONTH = { from: '2026-12-01', to: TODAY };
const SPENT = 'Neye harcandı';
const PAID = 'Ödemeler';
const ADD = 'Gider ekle';

beforeEach(() => {
  Element.prototype.scrollIntoView = jest.fn(); // jsdom'da yoktur.
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  ['me', 'setup', 'day', 'entries', 'expenseSummary', 'createEntry', 'updateEntry', 'entryHistory'].forEach(
    (name) => jest.spyOn(ledgerApi, name).mockResolvedValue([])
  );
  as();
  setupOf([store(1, 'Merkez'), store(2, 'Çarşı')]);
  ledgerApi.day.mockResolvedValue(locked());
  ledgerApi.expenseSummary.mockResolvedValue(SUMMARY);
  ledgerApi.entries.mockResolvedValue(pageOf([expense(1)]));
});

describe('dönem', () => {
  // Cihazın saati başka bir ayda; ay sunucunun gününden gelmeli.
  test('varsayılan, sunucunun gününe göre içinde bulunulan aydır', async () => {
    as({ today: '2031-02-03' });
    await show();
    expect(heading()).toBe('Şubat giderleri: -₺40.000,00');
    const month = { from: '2031-02-01', to: '2031-02-03' };
    expect(lastOf('expenseSummary')).toEqual(month);
    expect(lastOf('entries')).toEqual({ type: 'EXPENSE', ...month, page: 0 });
    expect(screen.getByTestId('address')).toBeEmptyDOMElement();
  });

  test('dönem adreste durur, "Bu ay" varsayılana döner', async () => {
    await show('?from=2026-11-01&to=2026-11-30');
    expect(heading()).toBe('Kasım giderleri: -₺40.000,00');
    await write('Bitiş', '2026-11-15');
    expect(heading()).toBe('Seçilen dönemin giderleri: -₺40.000,00');
    expect(screen.getByTestId('address')).toHaveTextContent('?from=2026-11-01&to=2026-11-15');
    await press('Bu ay');
    expect(lastOf('expenseSummary')).toEqual(MONTH);
    // Ay değişince sayfa da yeni aya geçsin diye bu ay adrese yazılmaz.
    expect(screen.getByTestId('address')).toBeEmptyDOMElement();
    expect(screen.getByRole('button', { name: 'Bu ay' })).toHaveAttribute('aria-pressed', 'true');
  });

  test('"Geçen ay" önceki ayın tamamını ister', async () => {
    await show();
    await press('Geçen ay');
    expect(lastOf('expenseSummary')).toEqual({ from: '2026-11-01', to: '2026-11-30' });
    expect(heading()).toMatch(/^Kasım giderleri/);
  });

  test('tarih boşaltılınca bütün zamanlar istenmez, son dönem kalır', async () => {
    await show('?from=2026-11-05&to=2026-11-30');
    ledgerApi.expenseSummary.mockClear();
    await write('Başlangıç', '');
    expect(ledgerApi.expenseSummary).not.toHaveBeenCalled();
    expect(screen.getByLabelText('Başlangıç')).toHaveValue('2026-11-05');
    expect(screen.getByTestId('address')).toHaveTextContent('?from=2026-11-05&to=2026-11-30');
  });

  test('"Bu ay" uygulanmayı bekleyen tarihi de bırakır', async () => {
    await show('?from=2026-11-05');
    const end = screen.getByLabelText('Bitiş');
    fireEvent.change(end, { target: { value: '2026-12-20' } });
    await press('Bu ay');
    expect(screen.getByLabelText('Bitiş')).toHaveValue(TODAY);
    await act(() => new Promise((done) => setTimeout(done, 800)));
    expect(screen.getByTestId('address')).toBeEmptyDOMElement();
  });

  test('bozuk adres değerleri ve başka sayfanın süzgeçleri yok sayılır', async () => {
    await show('?from=dün&branchId=77&type=SALE&q=masa');
    expect(lastOf('entries')).toEqual({ type: 'EXPENSE', ...MONTH, page: 0 });
  });

  test('ters aralık istenmez, eski rakam da kalmaz', async () => {
    await show();
    ledgerApi.entries.mockClear();
    await write('Bitiş', '2026-11-20');
    expect(ledgerApi.entries).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('Başlangıç, bitişten sonra olamaz.');
    expect(heading()).toBe('Giderler');
    expect(screen.queryByRole('region', { name: SPENT })).not.toBeInTheDocument();
  });

  test('yeni dönemin toplamı gelene kadar başlıkta eskisi yazmaz', async () => {
    await show();
    ledgerApi.expenseSummary.mockReturnValue(new Promise(() => {}));
    await write('Başlangıç', '2026-12-10');
    expect(heading()).toBe('Seçilen dönemin giderleri');
  });
});

describe('türlere göre dağılım', () => {
  test('tutar ve pay yazıyla da okunur, çubuk en büyüğe göredir', async () => {
    await show();
    const lines = within(region(SPENT)).getAllByRole('listitem');
    expect(lines.map(({ textContent }) => textContent)).toEqual([
      'Kira₺35.000,00 %87,5',
      'Nakliye₺4.990,00 %12,5',
      'Banka kesintisi₺10,00 %0,1’den az',
    ]);
    const widths = screen.getAllByTestId('spent-bar').map(({ style }) => style.width);
    expect(widths).toEqual(['100%', `${(4990 / 35000) * 100}%`, '1%']);
  });

  test('banka kesintisinin gider türü olmadığı yazar', async () => {
    await show();
    expect(region(SPENT)).toHaveTextContent(
      'Banka kesintisi seçilen bir gider türü değildir: yatan para işlenince kendiliğinden yazılır, ödemeler ' +
        'listesinde yer almaz.'
    );
  });

  test('mağaza seçilince ikisi de o mağaza için istenir, kesintinin nerede olduğu yazar', async () => {
    await show();
    ledgerApi.expenseSummary.mockResolvedValue({ total: 35000, lines: SUMMARY.lines.slice(0, 1) });
    await write('Mağaza', '1');
    expect(lastOf('expenseSummary')).toEqual({ ...MONTH, branchId: 1 });
    expect(lastOf('entries')).toEqual({ type: 'EXPENSE', ...MONTH, branchId: 1, page: 0 });
    expect(region(SPENT)).toHaveTextContent('yalnızca “Tüm mağazalar” görünümünde yer alır');
  });
});

describe('ödeme listesi', () => {
  test('gün, açıklama, tür ve tutar görünür; sayfalanır, dönem değişince başa döner', async () => {
    ledgerApi.entries.mockResolvedValue(pageOf([expense(1)], { totalPages: 2, totalElements: 35 }));
    await show();
    expect(region(PAID)).toHaveTextContent('35 kayıt');
    expect(within(region(PAID)).getAllByRole('listitem')[0]).toHaveTextContent(
      '26 Ara Müşteri teslimatı Nakliye · Nakit, Merkez, Ana Kasa -₺2.200,00'
    );
    await press('2');
    expect(lastOf('entries')).toMatchObject({ page: 1 });
    expect(ledgerApi.expenseSummary).toHaveBeenCalledTimes(1);
    ledgerApi.entries.mockClear();
    await write('Başlangıç', '2026-12-05');
    expect(ledgerApi.entries.mock.calls.map(([{ page }]) => page)).toEqual([0]);
  });

  test('gider yoksa boş metinler görünür', async () => {
    ledgerApi.expenseSummary.mockResolvedValue(NOTHING);
    ledgerApi.entries.mockResolvedValue(pageOf([], { totalPages: 0 }));
    await show();
    expect(region(SPENT)).toHaveTextContent('Bu dönemde gider yok.');
    expect(region(PAID)).toHaveTextContent('Bu dönemde gider girilmemiş.');
  });

  test('biri yüklenemezse öteki durur, yeniden denenir', async () => {
    ledgerApi.expenseSummary.mockRejectedValueOnce(LOST);
    await show();
    expect(heading()).toBe('Aralık giderleri');
    expect(within(region(SPENT)).getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
    expect(region(PAID)).toHaveTextContent('Müşteri teslimatı');
    await press(/Tekrar Dene/);
    expect(heading()).toBe('Aralık giderleri: -₺40.000,00');
  });
});

describe('gider ekleme', () => {
  test('sunucunun bugünüyle açılır; kayıttan sonra özet ve liste ekrandaki dönemle yenilenir', async () => {
    await show('?from=2026-11-01&to=2026-11-30&branchId=1');
    await press(ADD);
    expect(screen.getByRole('dialog', { name: ADD })).toBeInTheDocument();
    expect(screen.getByLabelText('Tarih')).toHaveValue(TODAY);
    await write('Tutar (₺)', '640');
    await act(async () => void fireEvent.click(screen.getByLabelText('Nakliye')));
    ledgerApi.createEntry.mockResolvedValue(expense(9, { date: TODAY, amount: 640 }));
    ledgerApi.expenseSummary.mockClear();
    ledgerApi.entries.mockClear();
    await press('Kaydet');
    expect(ledgerApi.createEntry.mock.calls[0][0]).toMatchObject({
      type: 'EXPENSE',
      date: TODAY,
      registerId: 11,
      categoryId: 8,
    });
    const november = { from: '2026-11-01', to: '2026-11-30', branchId: 1 };
    expect(ledgerApi.expenseSummary.mock.calls).toEqual([[november]]);
    expect(ledgerApi.entries.mock.calls).toEqual([[{ type: 'EXPENSE', ...november, page: 0 }]]);
    // Kasım listesinde görünmeyecek kaydı kişi "olmadı" sanmasın.
    expect(screen.getByText('Gider eklendi. 28 Aralık Pazartesi gününe yazıldı.')).toBeInTheDocument();
  });

  test('eski gideri düzeltmek kendi tarihini gönderir', async () => {
    await show();
    await press(/Müşteri teslimatı/);
    ledgerApi.updateEntry.mockResolvedValue(expense(1));
    screen.getByRole('button', { name: /Müşteri teslimatı/ }).focus();
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(1, expect.objectContaining({ date: '2026-12-26' }));
    expect(screen.getByText('Kayıt düzeltildi.')).toBeInTheDocument();
  });

  test.each([
    ['yönetici', { admin: true, levels: {} }, 'VIEW'],
    ['Yönetir', {}, 'MANAGE'],
    ['Kayıt girer', {}, 'RECORD'],
  ])('%s ekleyebilir', async (_, extra, level) => {
    as(extra);
    setupOf([store(1, 'Merkez', level)]);
    await show();
    expect(button(ADD)).toBeEnabled();
  });

  test('yalnızca gören kişiye düğme çıkmaz, giderler okunur', async () => {
    setupOf([store(1, 'Merkez', 'VIEW')]);
    await show();
    noButton(ADD);
    expect(region(PAID)).toHaveTextContent('Müşteri teslimatı');
  });

  test('etkin kasa yokken de kartla ve hesaptan ödenen gider girilir', async () => {
    setupOf([
      store(1, 'Merkez', 'RECORD', [{ id: 11, name: 'Ana Kasa', openingDate: '2026-12-01', active: false }]),
    ]);
    await show();
    await press(ADD);
    expect(within(screen.getByRole('dialog')).getByRole('radio', { name: 'Bankadan ödenen' })).toBeChecked();
  });

  test('bugünün kasaları kapandıysa da kartla ve hesaptan ödenen gider girilir', async () => {
    setupOf([store(1, 'Merkez', 'RECORD')]);
    ledgerApi.day.mockResolvedValue(locked(11));
    await show();
    await press(ADD);
    expect(within(screen.getByRole('dialog')).getByRole('radio', { name: 'Bankadan ödenen' })).toBeChecked();
  });

  test('yöneten kişi geçmiş güne yazabildiği için bugün kapalıyken de ekler', async () => {
    setupOf([store(1, 'Merkez')]);
    ledgerApi.day.mockResolvedValue(locked(11));
    await show();
    await press(ADD);
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('radio', { name: /nakit/i }));
    expect(within(screen.getByRole('dialog')).getByText(/gün kapalı/)).toBeInTheDocument();
  });

  test('günün kilitleri öğrenilemezse ekleme engellenmez', async () => {
    ledgerApi.day.mockRejectedValue(LOST);
    await show();
    expect(button(ADD)).toBeEnabled();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  test('hiç kasa yokken yönetici eklemeye yönlendirilir', async () => {
    as({ admin: true });
    setupOf([]);
    await show();
    expect(heading()).toBe('Giderler');
    expect(screen.getByText('Henüz kasa yok')).toBeInTheDocument();
    expect(button('Mağazalar ve yetkiler')).toBeInTheDocument();
  });
});
