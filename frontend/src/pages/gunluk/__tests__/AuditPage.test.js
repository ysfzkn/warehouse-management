import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter, useLocation } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import '../AuditPage'; // lazy sayfanın ilk derlenmesi ilk testin bekleme süresine girmesin
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const store = (id, name, level = 'MANAGE') => ({
  id,
  name,
  active: true,
  level,
  registers: [{ id: id * 10 + 1, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
});
const ELEKTRIK = {
  id: 40,
  type: 'EXPENSE',
  method: 'TRANSFER',
  date: '2026-12-20',
  createdAt: '2026-12-20T10:00:00',
  amount: 900,
  branchId: 1,
  branchName: 'Merkez',
  registerId: null,
  registerName: null,
  counterRegisterId: null,
  bankId: 5,
  bankName: 'Ziraat Bankası',
  categoryId: 8,
  categoryName: 'Fatura',
  description: 'Elektrik',
  createdBy: 'ayse',
  cancelledAt: null,
  editable: true,
  lockReason: null,
  version: 1,
};
const then = (extra) => ({
  type: 'EXPENSE',
  method: 'TRANSFER',
  date: '2026-12-20',
  amount: 900,
  branchName: 'Merkez',
  registerName: null,
  bankName: 'Ziraat Bankası',
  categoryName: 'Fatura',
  description: 'Elektrik',
  ...extra,
});
const row = (id, action, extra) => ({
  id,
  subjectType: 'ENTRY',
  subjectId: 40,
  action,
  changedBy: 'ayse',
  changedAt: `${TODAY}T14:05:00`,
  reason: null,
  before: null,
  after: null,
  entry: ELEKTRIK,
  ...extra,
});
const closing = {
  registerName: 'Ana Kasa',
  branchName: 'Merkez',
  date: '2026-12-27',
  counted: 950,
  expected: 1000,
};
const ROWS = [
  row(4, 'CANCEL', { changedBy: 'mehmet', reason: 'İki kez girilmiş', before: then({ amount: 900 }) }),
  row(3, 'UPDATE', { before: then({ amount: 750 }), after: then() }),
  row(2, 'CREATE', { changedAt: '2026-12-20T10:00:00', after: then({ amount: 750 }) }),
  row(1, 'CLOSE', { subjectType: 'CLOSING', changedAt: '2026-12-20T09:00:00', after: closing, entry: null }),
];
const pageOf = (content, extra) => ({
  content,
  page: 0,
  totalPages: 1,
  totalElements: content.length,
  metadata: {},
  ...extra,
});
const Address = () => <p data-testid="address">{useLocation().search}</p>;
const show = async (query = '') => {
  render(
    <MemoryRouter initialEntries={[`/gunluk/kayitlar${query}`]}>
      <AdminToastProvider>
        <GunlukLayout />
      </AdminToastProvider>
      <Address />
    </MemoryRouter>
  );
  await screen.findByRole('heading', { level: 1, name: 'İşlem kayıtları' });
  await waitFor(() => expect(screen.queryByText('Yükleniyor…')).not.toBeInTheDocument());
};
const choose = (label, value) =>
  act(async () => void fireEvent.change(screen.getByLabelText(label), { target: { value } }));
const asked = () => ledgerApi.audit.mock.calls.at(-1)[0];
const rowOf = (text) => screen.getAllByRole('listitem').find((item) => item.textContent.includes(text));

beforeEach(() => {
  localStorage.clear();
  ['me', 'setup', 'audit', 'auditPeople', 'entryHistory'].forEach((name) => jest.spyOn(ledgerApi, name));
  ledgerApi.me.mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: TODAY });
  ledgerApi.setup.mockResolvedValue({
    branches: [store(1, 'Merkez'), store(2, 'Çarşı')],
    banks: [{ id: 5, name: 'Ziraat Bankası', active: true }],
    categories: [{ id: 8, name: 'Fatura', active: true }],
  });
  ledgerApi.audit.mockResolvedValue(pageOf(ROWS));
  ledgerApi.auditPeople.mockResolvedValue(['ayse', 'mehmet']);
  ledgerApi.entryHistory.mockResolvedValue([]);
});

test('kim, ne zaman, neyi neye çevirdi okunur', async () => {
  await show();
  expect(rowOf('mehmet sildi')).toHaveTextContent('mehmet sildi');
  expect(rowOf('mehmet sildi')).toHaveTextContent('14:05');
  expect(rowOf('mehmet sildi')).toHaveTextContent('Sebep: İki kez girilmiş');
  const edited = rowOf('ayse düzeltti');
  expect(edited).toHaveTextContent('Tutar: ₺750,00 → ₺900,00');
  expect(edited).toHaveTextContent('Merkez');
  expect(edited).toHaveTextContent('20.12.2026 gününün kaydı');
  expect(edited).not.toHaveTextContent(/kasa/i);
  expect(rowOf('ayse günü kapattı')).toHaveTextContent('Fark -₺50,00');
});

test('eklenen kaydın o günkü tutarı yazar, sonradan düzeltilen hâli değil', async () => {
  await show();
  expect(rowOf('ayse ekledi')).toHaveTextContent('-₺750,00');
});

test('tahsilatın müşterisi kendi eski hâlinde yazmasa da görünür', async () => {
  const collection = {
    ...ELEKTRIK,
    type: 'INSTALMENT_COLLECTION',
    categoryName: null,
    customerName: 'Ali Kaya',
  };
  const before = then({ type: 'INSTALMENT_COLLECTION', categoryName: null, customerName: null });
  ledgerApi.audit.mockResolvedValue(pageOf([row(4, 'CANCEL', { entry: collection, before })]));
  await show();
  expect(rowOf('ayse sildi')).toHaveTextContent('Ali Kaya');
});

test('silinen kaydın son hâli yazar', async () => {
  ledgerApi.audit.mockResolvedValue(pageOf([row(4, 'CANCEL', { before: then({ amount: 640 }) })]));
  await show();
  expect(rowOf('ayse sildi')).toHaveTextContent('-₺640,00');
});

test('kişi, işlem, tür ve mağaza sunucuya sorulur ve adreste durur', async () => {
  await show();
  await choose('Kim yaptı', 'mehmet');
  await choose('Ne yaptı', 'CANCEL');
  await choose('Kayıt türü', 'EXPENSE');
  await choose('Mağaza', '2');
  expect(asked()).toEqual({ changedBy: 'mehmet', action: 'CANCEL', type: 'EXPENSE', branchId: 2, page: 0 });
  expect(screen.getByTestId('address')).toHaveTextContent('changedBy=mehmet');
  await act(async () => void fireEvent.click(screen.getByRole('button', { name: 'Temizle' })));
  expect(asked()).toEqual({ page: 0 });
});

test('mağaza seçenekleri yalnızca yönetilenlerdir', async () => {
  ledgerApi.me.mockResolvedValue({ admin: false, hasAccess: true, levels: { 1: 'MANAGE' }, today: TODAY });
  ledgerApi.setup.mockResolvedValue({
    branches: [store(1, 'Merkez'), store(2, 'Çarşı'), store(3, 'Depo', 'VIEW')],
    banks: [],
    categories: [],
  });
  await show('?branchId=3');
  const names = [...screen.getByLabelText('Mağaza').options].map((option) => option.textContent);
  expect(names).toEqual(['Tüm mağazalar', 'Merkez', 'Çarşı']);
  expect(asked()).toEqual({ page: 0 });
});

test('satırdan kaydın penceresi açılır', async () => {
  await show();
  await act(
    async () =>
      void fireEvent.click(within(rowOf('mehmet sildi')).getByRole('button', { name: /kaydını aç/ }))
  );
  expect(await screen.findByRole('dialog')).toBeInTheDocument();
  await waitFor(() => expect(screen.queryByText('Geçmiş yükleniyor…')).not.toBeInTheDocument());
});

test('boş sonuç ile hata ayrı görünür', async () => {
  ledgerApi.audit.mockResolvedValue(pageOf([]));
  await show('?action=REOPEN');
  expect(screen.getByText('Bu filtrelere uyan işlem yok')).toBeInTheDocument();
  ledgerApi.audit.mockRejectedValue(new Error('Network Error'));
  await choose('Ne yaptı', 'CLOSE');
  expect(await screen.findByText('İşlem kayıtları yüklenemedi')).toBeInTheDocument();
});
