import React from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import BankMoveModal from '../BankMoveModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const MERKEZ = {
  id: 1,
  name: 'Merkez',
  level: 'MANAGE',
  active: true,
  registers: [{ id: 11, name: 'Ana Kasa', openingDate: '2026-12-10', active: true }],
};
const ZIRAAT = { id: 5, name: 'Ziraat Bankası', active: true };
const IS = { id: 6, name: 'İş Bankası', active: true };
const GARANTI = { id: 7, name: 'Garanti', active: true };
const ESKI = { id: 8, name: 'Eski Banka', active: false };
const TRANSFER = {
  id: 60,
  type: 'BANK_TRANSFER',
  method: null,
  date: '2026-12-05',
  createdAt: '2026-12-05T15:10:00',
  amount: 5000,
  registerId: null,
  bankId: 5,
  bankName: 'Ziraat Bankası',
  counterBankId: 6,
  counterBankName: 'İş Bankası',
  description: null,
  createdBy: 'yonetici',
  editable: true,
  lockReason: null,
  version: 2,
};
const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();

const Page = (props) =>
  useLedgerSetup().setup && (
    <BankMoveModal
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
const FROM = 'Hangi bankadan';
const TO = 'Hangi bankaya';
const sides = () => [field(FROM), field(TO)].map(({ selectedOptions }) => selectedOptions[0].textContent);
const banksAre = (...banks) =>
  ledgerApi.setup.mockResolvedValue({ branches: [MERKEZ], banks, categories: [] });

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  onReload.mockResolvedValue(undefined);
  ['me', 'setup', 'day', 'createEntry', 'updateEntry', 'cancelEntry', 'entryHistory'].forEach((name) =>
    jest.spyOn(ledgerApi, name)
  );
  ledgerApi.me.mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: TODAY });
  banksAre(ZIRAAT, IS, GARANTI, ESKI);
  ledgerApi.createEntry.mockImplementation(async (body) => ({ ...TRANSFER, ...body }));
  ledgerApi.updateEntry.mockImplementation(async (id, body) => ({ ...TRANSFER, ...body }));
  ledgerApi.cancelEntry.mockResolvedValue({ ...TRANSFER, editable: false });
  ledgerApi.entryHistory.mockResolvedValue([]);
});

describe('virman', () => {
  const NEW = { type: 'BANK_TRANSFER', preset: { bankId: 5 } };

  test('iki bankayla kaydedilir; kasa sorulmaz ve gönderilmez', async () => {
    await show(NEW);
    expect(screen.queryByLabelText(/kasa/i)).not.toBeInTheDocument();
    expect([...field(TO).options].map((option) => option.textContent)).not.toContain('Eski Banka (pasif)');
    write('Tutar (₺)', '5.000');
    await press('Kaydet');
    expect(screen.getByText('Paranın gideceği bankayı seçin.')).toBeInTheDocument();
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
    write(TO, '6');
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith({
      requestId: expect.any(String),
      type: 'BANK_TRANSFER',
      amount: 5000,
      date: TODAY,
      bankId: 5,
      counterBankId: 6,
      description: null,
    });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('yalnızca iki etkin banka varsa karşı banka seçili gelir', async () => {
    banksAre(ZIRAAT, IS, ESKI);
    await show(NEW);
    expect(sides()).toEqual(['Ziraat Bankası', 'İş Bankası']);
  });

  test('düğme iki bankanın yerini değiştirir', async () => {
    await show(NEW);
    write(TO, '7');
    await press('Yerlerini değiştir');
    expect(sides()).toEqual(['Garanti', 'Ziraat Bankası']);
  });

  test('karşı taraftaki banka seçilirse yer değiştirirler, iki taraf aynı olamaz', async () => {
    await show(NEW);
    write(TO, '7');
    write(FROM, '7');
    expect(sides()).toEqual(['Garanti', 'Ziraat Bankası']);
    write(TO, '7');
    expect(sides()).toEqual(['Ziraat Bankası', 'Garanti']);
  });

  test('ileri tarih kabul edilmez, kasa açılışından önceki gün kabul edilir', async () => {
    await show({ ...NEW, preset: { bankId: 5 } });
    write('Tutar (₺)', '10');
    write(TO, '6');
    write('Tarih', '2026-12-29');
    await press('Kaydet');
    expect(screen.getByText('Bugünü ya da geçmiş bir günü seçin.')).toBeInTheDocument();
    write('Tarih', '2026-11-01');
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith(expect.objectContaining({ date: '2026-11-01' }));
  });

  test('kendi tarihi ve sürümüyle düzeltilir', async () => {
    await show({ entry: TRANSFER });
    expect(screen.getByRole('dialog', { name: 'Virmanı düzelt' })).toBeInTheDocument();
    write('Tutar (₺)', '500');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(60, {
      type: 'BANK_TRANSFER',
      amount: 500,
      date: '2026-12-05',
      bankId: 5,
      counterBankId: 6,
      description: null,
      version: 2,
    });
  });

  test('başkası değiştirdiyse güncel hâli kendi gününden yüklenir', async () => {
    await show({ entry: TRANSFER });
    ledgerApi.updateEntry.mockRejectedValueOnce(
      Object.assign(new Error('eski'), {
        response: { status: 409, data: { errorCode: 'LEDGER_004', message: 'eski' } },
      })
    );
    ledgerApi.day.mockResolvedValue({ transfers: [{ ...TRANSFER, amount: 7000, version: 3 }] });
    await press('Kaydet');
    expect(ledgerApi.day).toHaveBeenCalledWith({ date: '2026-12-05' });
    expect(field('Tutar (₺)')).toHaveValue('7.000,00');
  });

  test('sebep yazarak iptal edilir', async () => {
    await show({ entry: TRANSFER });
    await press('Kaydı sil');
    expect(screen.getByRole('dialog', { name: 'Virmanı sil' })).toHaveTextContent(
      '₺5.000,00 ilk hesaba geri döner.'
    );
    write('Silme sebebi', 'Yanlış');
    await press('Sil');
    expect(ledgerApi.cancelEntry).toHaveBeenCalledWith(60, { reason: 'Yanlış', version: 2 });
  });

  test('kilitli kayıtta hiçbir şey değiştirilemez', async () => {
    await show({ entry: { ...TRANSFER, editable: false, lockReason: 'Yetkiniz yok.' } });
    expect(screen.getByRole('dialog', { name: 'Virman kaydı' })).toHaveTextContent('Yetkiniz yok.');
    [FROM, TO, 'Tarih'].forEach((label) => expect(field(label)).toBeDisabled());
    expect(screen.getByRole('button', { name: 'Yerlerini değiştir' })).toBeDisabled();
  });
});

describe.each([
  ['BANK_IN', 'Hesaba gelen para', 'satış sayılmaz', 'Paranın neden geldiğini yazın', 'hesaptan düşer.'],
  ['BANK_OUT', 'Hesaptan ödeme', 'gider sayılmaz', 'Ödemenin ne için olduğunu yazın', 'hesaba geri eklenir.'],
])('%s', (type, title, note, problem, cancelled) => {
  test('açıklamasız kaydedilmez; kasa sorulmaz; bankası ve mağazasıyla gider', async () => {
    await show({ type, preset: { method: 'TRANSFER', bankId: 6 } });
    expect(screen.getByRole('dialog', { name: title })).toHaveTextContent(note);
    expect(screen.queryByLabelText(/kasa|mağaza/i)).not.toBeInTheDocument();
    write('Tutar (₺)', '200');
    await press('Kaydet');
    expect(field('Açıklama')).toHaveAccessibleDescription(expect.stringContaining(problem));
    expect(ledgerApi.createEntry).not.toHaveBeenCalled();
    write('Açıklama', 'Kart borcu');
    await press('Kaydet');
    expect(ledgerApi.createEntry).toHaveBeenCalledWith({
      requestId: expect.any(String),
      type,
      amount: 200,
      date: TODAY,
      branchId: 1,
      bankId: 6,
      description: 'Kart borcu',
    });
  });

  test('düzeltilir ve iptalin etkisi yazılır', async () => {
    await show({
      entry: {
        ...TRANSFER,
        type,
        date: '2026-12-20',
        branchId: 1,
        counterBankId: null,
        description: 'Borç',
      },
    });
    write('Tutar (₺)', '300');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      60,
      expect.objectContaining({ type, amount: 300, bankId: 5, branchId: 1, version: 2 })
    );
    await press('Kaydı sil');
    expect(screen.getByRole('dialog')).toHaveTextContent(`₺5.000,00 ${cancelled}`);
  });
});
