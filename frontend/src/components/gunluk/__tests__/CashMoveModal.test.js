import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import CashMoveModal from '../CashMoveModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const register = (id, name) => ({ id, name, openingDate: '2026-12-01', active: true });
const MERKEZ = {
  id: 1,
  name: 'Merkez',
  level: 'MANAGE',
  active: true,
  registers: [register(11, 'Ana Kasa'), register(12, 'Aksesuar Kasası')],
};
const CARSI = {
  id: 2,
  name: 'Çarşı',
  level: 'RECORD',
  active: true,
  registers: [register(21, 'Şube Kasası')],
};
const DEPOSIT = {
  id: 50,
  type: 'BANK_DEPOSIT',
  method: null,
  date: '2026-12-20',
  createdAt: '2026-12-20T15:10:00',
  amount: 5000,
  branchName: 'Merkez',
  registerId: 11,
  registerName: 'Ana Kasa',
  counterRegisterId: null,
  bankId: 5,
  bankName: 'Ziraat Bankası',
  description: null,
  createdBy: 'ayse',
  editable: true,
  lockReason: null,
  version: 1,
};
const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();

const Page = (props) =>
  useLedgerSetup().setup && (
    <CashMoveModal
      date={TODAY}
      branchId={null}
      onSaved={onSaved}
      onClose={onClose}
      onReload={onReload}
      {...props}
    />
  );
const show = async (props) => {
  render(
    <AdminToastProvider>
      <LedgerSetupProvider>
        <Page {...props} />
      </LedgerSetupProvider>
    </AdminToastProvider>
  );
  await screen.findByRole('dialog');
  await waitFor(() => expect(screen.queryByText('Geçmiş yükleniyor…')).not.toBeInTheDocument());
};
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const options = (label) => [...field(label).options].map((option) => option.textContent);

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  ['me', 'setup', 'createEntry', 'updateEntry', 'entryHistory'].forEach((name) =>
    jest.spyOn(ledgerApi, name)
  );
  ledgerApi.me.mockResolvedValue({ admin: false, hasAccess: true, levels: {}, today: TODAY });
  ledgerApi.setup.mockResolvedValue({
    branches: [MERKEZ, CARSI],
    banks: [{ id: 5, name: 'Ziraat Bankası', active: true }],
    categories: [],
  });
  ledgerApi.createEntry.mockImplementation(async (body) => ({ ...DEPOSIT, ...body }));
  ledgerApi.updateEntry.mockImplementation(async (id, body) => ({ ...DEPOSIT, ...body }));
  ledgerApi.entryHistory.mockResolvedValue([]);
});

test('kasadan bankaya: satırın kasası seçili gelir, banka zorunludur', async () => {
  await show({ type: 'BANK_DEPOSIT', registerId: 12 });
  expect(screen.getByRole('dialog', { name: 'Kasadan bankaya yatır' })).toBeInTheDocument();
  expect(screen.getByText('Kasadan düşer, satış ya da gider sayılmaz.')).toBeInTheDocument();
  expect(field('Hangi kasadan')).toHaveValue('12');
  write('Tutar (₺)', '5.000');
  await press('Kaydet');
  expect(screen.getByText('Bankayı seçin.')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('radio', { name: 'Ziraat Bankası' }));
  await press('Kaydet');
  expect(ledgerApi.createEntry).toHaveBeenCalledWith({
    requestId: expect.any(String),
    type: 'BANK_DEPOSIT',
    date: TODAY,
    amount: 5000,
    registerId: 12,
    counterRegisterId: null,
    bankId: 5,
    description: null,
  });
  expect(screen.getByText('Bankaya yatırma kaydedildi.')).toBeInTheDocument();
});

test.each([
  ['CASH_IN', 'Kasaya para koy', 'Kasadaki nakde eklenir, satış sayılmaz.'],
  ['CASH_OUT', 'Kasadan para al', 'Kasadaki nakitten düşer, gider sayılmaz.'],
])('%s açıklamasız kaydedilmez, banka sormaz', async (type, title, note) => {
  await show({ type, registerId: 11 });
  expect(screen.getByRole('dialog', { name: title })).toHaveTextContent(note);
  expect(screen.queryByRole('radiogroup')).not.toBeInTheDocument();
  write('Tutar (₺)', '200');
  await press('Kaydet');
  expect(field('Açıklama')).toBeInvalid();
  expect(ledgerApi.createEntry).not.toHaveBeenCalled();
  write('Açıklama', 'Para üstü');
  await press('Kaydet');
  expect(ledgerApi.createEntry).toHaveBeenCalledWith(
    expect.objectContaining({
      type,
      registerId: 11,
      bankId: null,
      counterRegisterId: null,
      description: 'Para üstü',
    })
  );
});

describe('aktarım', () => {
  test('hedef başka mağazadan da olabilir, kaynak kasa hedefte sunulmaz', async () => {
    await show({ type: 'REGISTER_TRANSFER', registerId: 11, branchId: 1 });
    expect(options('Hangi kasadan')).toEqual(['Merkez, Ana Kasa', 'Merkez, Aksesuar Kasası']);
    expect(options('Hangi kasaya')).toEqual(['Kasa seçin', 'Merkez, Aksesuar Kasası', 'Çarşı, Şube Kasası']);
    write('Tutar (₺)', '100');
    write('Hangi kasaya', '21');
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith(
      expect.objectContaining({ registerId: 11, counterRegisterId: 21, bankId: null })
    );
  });

  // Aksi hâlde listede olmayan eski hedef sessizce gönderilirdi.
  test('kaynak, seçili hedefle aynı yapılırsa hedef yeniden sorulur', async () => {
    await show({ type: 'REGISTER_TRANSFER', registerId: 11 });
    write('Tutar (₺)', '100');
    write('Hangi kasaya', '12');
    write('Hangi kasadan', '12');
    expect(field('Hangi kasaya')).toHaveValue('');
    await press('Kaydet');
    expect(screen.getByText('Paranın gideceği kasayı seçin.')).toBeInTheDocument();
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
  });

  test('tarih, iki mağazayı da yönetene açıktır', async () => {
    await show({ type: 'REGISTER_TRANSFER', registerId: 11 });
    write('Hangi kasaya', '12');
    expect(field('Tarih')).toBeEnabled();
    write('Hangi kasaya', '21');
    expect(field('Tarih')).toBeDisabled();
  });

  test('görülmeyen mağazanın kasası kilitli kayıtta adıyla durur', async () => {
    await show({
      entry: {
        ...DEPOSIT,
        type: 'REGISTER_TRANSFER',
        bankId: null,
        counterRegisterId: 99,
        counterRegisterName: 'Başka mağaza',
        editable: false,
        lockReason: 'Bu kaydı düzeltme yetkiniz yok.',
      },
    });
    expect(field('Hangi kasaya')).toHaveDisplayValue('Başka mağaza');
    expect(field('Hangi kasaya')).toBeDisabled();
  });
});

test('aktarımın günü kapanmış hedefi, gün değişip geri dönülünce de kabul edilmez', async () => {
  const closedDay = { date: TODAY, registerIds: [12] };
  await show({ type: 'REGISTER_TRANSFER', registerId: 11, closedDay });
  write('Tutar (₺)', '100');
  write('Tarih', '2026-12-27');
  write('Hangi kasaya', '12');
  write('Tarih', TODAY);
  await press('Kaydet');
  expect(screen.getByText('Bu kasanın günü kapalı. Başka bir kasa ya da gün seçin.')).toBeInTheDocument();
  expect(ledgerApi.createEntry).not.toHaveBeenCalled();
});

// Aksi hâlde para, basılan satırdan başka bir kasaya yazılırdı.
test.each([
  ['pasife alınmış', 99, undefined],
  ['günü kapanmış', 11, { date: TODAY, registerIds: [11] }],
])('istenen kasa %s ise yerine başkası seçilmez', async (_, registerId, closedDay) => {
  await show({ type: 'CASH_IN', registerId, closedDay, branchId: 2 });
  expect(field('Hangi kasaya')).toHaveValue('');
});

test.each([
  ['BANK_DEPOSIT', 'Bankaya yatırma kaydı'],
  ['CASH_IN', 'Para koyma kaydı'],
  ['CASH_OUT', 'Para alma kaydı'],
  ['REGISTER_TRANSFER', 'Aktarım kaydı'],
])('kilitli %s "düzelt" başlığıyla açılmaz', async (type, title) => {
  await show({ entry: { ...DEPOSIT, type, editable: false, lockReason: 'Yetkiniz yok.' } });
  expect(screen.getByRole('dialog', { name: title })).toBeInTheDocument();
});

test('yanlış yazılan yatırma kendi tarihi ve sürümüyle düzeltilir', async () => {
  await show({ entry: DEPOSIT });
  expect(screen.getByRole('dialog', { name: 'Bankaya yatırmayı düzelt' })).toBeInTheDocument();
  write('Tutar (₺)', '500');
  await press('Kaydet');
  expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
    50,
    expect.objectContaining({ type: 'BANK_DEPOSIT', amount: 500, date: '2026-12-20', version: 1 })
  );
});

test('sunucunun reddi pencerede görünür, yazılan durur', async () => {
  await show({ type: 'CASH_OUT', registerId: 11 });
  write('Tutar (₺)', '99999');
  write('Açıklama', 'Patron aldı');
  const message = 'Kasada bu kadar nakit yok: ₺100,00.';
  ledgerApi.createEntry.mockRejectedValueOnce(
    Object.assign(new Error(message), {
      response: { status: 409, data: { errorCode: 'LEDGER_002', message } },
    })
  );
  await press('Kaydet');
  expect(screen.getByRole('alert')).toHaveTextContent(message);
  expect(field('Tutar (₺)')).toHaveValue('99999');
});
