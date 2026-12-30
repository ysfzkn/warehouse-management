import React, { useState } from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import EntryModal from '../EntryModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const register = (id, name, extra) => ({ id, name, openingDate: '2026-12-01', active: true, ...extra });
const branch = (id, name, level, registers, extra) => ({
  id,
  name,
  level,
  active: true,
  registers,
  ...extra,
});
const MERKEZ = branch(1, 'Merkez', 'MANAGE', [register(11, 'Ana Kasa'), register(12, 'Aksesuar Kasası')]);
const CARSI = branch(2, 'Çarşı', 'RECORD', [register(21, 'Şube Kasası')]);
const BANKS = [
  { id: 5, name: 'Ziraat Bankası', active: true },
  { id: 7, name: 'Eski Banka', active: false },
];
const CATEGORIES = [
  { id: 8, name: 'Kira', active: true },
  { id: 9, name: 'Eski Tür', active: false },
];
const SALE = {
  id: 40,
  type: 'SALE',
  method: 'CARD',
  date: '2026-12-20',
  createdAt: '2026-12-20T10:15:30.123456',
  amount: 14900,
  branchId: 1,
  branchName: 'Merkez',
  registerId: null,
  registerName: null,
  counterRegisterId: null,
  bankId: 5,
  bankName: 'Ziraat Bankası',
  categoryId: null,
  description: 'Köşe koltuk',
  createdBy: 'ayse',
  editable: true,
  lockReason: null,
  version: 3,
};
const CASH_HINT = 'Seçtiğiniz kasadaki nakde eklenir.';
const LAST_REGISTER = 'gunluk_last_register:ayse';

const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();
const setupOf = (...branches) =>
  ledgerApi.setup.mockResolvedValue({ branches, banks: BANKS, categories: CATEGORIES });
const as = (me) =>
  ledgerApi.me.mockResolvedValue({ admin: false, hasAccess: true, levels: {}, today: TODAY, ...me });

const Page = (props) => {
  const { setup } = useLedgerSetup();
  const [open, setOpen] = useState(true);
  const closing = (callback) => () => {
    callback();
    setOpen(false);
  };
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        Yeniden aç
      </button>
      {open && setup && (
        <EntryModal
          type="SALE"
          date={TODAY}
          branchId={null}
          onSaved={closing(onSaved)}
          onClose={closing(onClose)}
          onReload={onReload}
          {...props}
        />
      )}
    </>
  );
};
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
const group = (name) => screen.getByRole('radiogroup', { name });
const choices = (name) =>
  within(group(name))
    .getAllByRole('radio')
    .map((radio) => radio.labels[0].textContent);
const pick = (name) => fireEvent.click(screen.getByRole('radio', { name }));
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const options = (label) => [...field(label).options].map((option) => option.textContent);
const sent = () => ledgerApi.createEntry.mock.calls.map(([body]) => body);
const refused = (status, errorCode, message) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });
const lost = () => new Error('Network Error');
const REGISTER = 'Mağaza ve kasa';

beforeEach(() => {
  localStorage.clear();
  localStorage.setItem('auth_user', 'ayse');
  onReload.mockResolvedValue(undefined);
  ['me', 'setup', 'day', 'createEntry', 'updateEntry', 'cancelEntry', 'entryHistory'].forEach((name) =>
    jest.spyOn(ledgerApi, name)
  );
  as({ admin: true });
  setupOf(MERKEZ, CARSI);
  ledgerApi.createEntry.mockImplementation(async (body) => ({ ...SALE, ...body, version: 0 }));
  ledgerApi.updateEntry.mockImplementation(async (id, body) => ({ ...SALE, ...body }));
  ledgerApi.cancelEntry.mockResolvedValue({ ...SALE, editable: false });
  ledgerApi.entryHistory.mockResolvedValue([]);
  ledgerApi.day.mockResolvedValue({ income: [SALE], expenses: [], transfers: [], registers: [] });
});

describe('yeni kayıt', () => {
  test('tutar ilk alandır, ondalık klavye açar ve odaktadır', async () => {
    await show();
    await waitFor(() => expect(field('Tutar (₺)')).toHaveFocus());
    expect(field('Tutar (₺)')).toHaveAttribute('inputmode', 'decimal');
  });

  test('kart seçilince banka sorulur, bankasız kaydedilmez', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    expect(screen.queryByRole('radiogroup', { name: 'Hangi banka' })).not.toBeInTheDocument();
    pick('Kredi kartı');
    expect(choices('Hangi banka')).toEqual(['Ziraat Bankası']);
    await press('Kaydet');
    expect(screen.getByText('Bankayı seçin.')).toBeInTheDocument();
    expect(group('Hangi banka')).toHaveFocus();
    expect(sent()).toEqual([]);
    pick('Ziraat Bankası');
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ method: 'CARD', bankId: 5 })]);
  });

  test('1250.50 yazınca 1250.5 gönderilir', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '1250.50');
    await press('Kaydet');
    expect(sent()).toEqual([
      {
        requestId: expect.any(String),
        type: 'SALE',
        method: 'CASH',
        date: TODAY,
        amount: 1250.5,
        registerId: 21,
        bankId: null,
        categoryId: null,
        description: null,
        expectedCommission: null,
        customerName: null,
        customerPhone: null,
      },
    ]);
    expect(onSaved).toHaveBeenCalledTimes(1);
    expect(screen.getByText('Satış eklendi.')).toBeInTheDocument();
  });

  test('hatadan sonra aynı requestId, yeniden açılan pencerede yenisi kullanılır', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    ledgerApi.createEntry.mockRejectedValueOnce(refused(409, 'LEDGER_001', 'Bu kasanın günü kapalı.'));
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('Bu kasanın günü kapalı.');
    await press('Kaydet');
    await press('Yeniden aç');
    write('Tutar (₺)', '100');
    await press('Kaydet');
    const [first, second, third] = sent().map(({ requestId }) => requestId);
    expect(second).toBe(first);
    expect(third).not.toBe(first);
  });

  test('kaydederken düğme kilitlenir', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    ledgerApi.createEntry.mockReturnValue(new Promise(() => {}));
    await press('Kaydet');
    expect(screen.getByRole('button', { name: 'Kaydediliyor…' })).toBeDisabled();
    fireEvent.submit(field('Tutar (₺)').form);
    expect(ledgerApi.createEntry).toHaveBeenCalledTimes(1);
  });

  test('karttan nakde dönünce gizlenen banka gönderilmez', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    pick('Kredi kartı');
    pick('Ziraat Bankası');
    pick('Nakit');
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ method: 'CASH', bankId: null })]);
  });

  test('yanıtı kaybolan 100, 1.000 yapılıp yeniden kaydedilince başarı sayılmaz', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    write('Tutar (₺)', '1000');
    const first = { ...SALE, id: 41, amount: 100, method: 'CASH', bankId: null, registerId: 21, version: 0 };
    ledgerApi.createEntry.mockResolvedValue({ ...first, date: TODAY, description: null });
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('₺100,00 olarak kaydedilmiş');
    expect(field('Tutar (₺)')).toHaveValue('1000');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      41,
      expect.objectContaining({ amount: 1000, version: 0 })
    );
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('yanıtsız kayıttan sonra kapatılınca uyarılır ve gün yenilenir', async () => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    await press('Vazgeç');
    expect(
      screen.getByText('Kayıt yapılmış olabilir. Yeniden girmeden önce günün listesine bakın.')
    ).toBeInTheDocument();
    expect(onReload).toHaveBeenCalledTimes(1);
  });

  test.each([
    ['SALE', 'Nakit', CASH_HINT],
    ['SALE', 'Kredi kartı', 'Banka ödeyene kadar “Bankada bekliyor” görünür.'],
    ['SALE', 'Havale', 'Seçtiğiniz bankadaki hesaba geçmiş sayılır.'],
    ['EXPENSE', 'Kasadan nakit', 'Seçtiğiniz kasadaki nakitten düşer.'],
    ['EXPENSE', 'Kredi kartı', 'Kartla ödenir; kart borcu ayrıca “Ödeme yap” ile girilir.'],
    ['EXPENSE', 'Havale', 'Seçtiğiniz bankadaki hesaptan düşer.'],
    ['EXPENSE', 'Bankadan ödenen', 'Senet, otomatik ödeme gibi. Seçtiğiniz bankadaki hesaptan düşer.'],
  ])('%s, %s: etkisi yazılır', async (type, method, hint) => {
    await show({ type });
    pick(method);
    expect(screen.getByText(hint)).toBeInTheDocument();
  });

  test('bankadan ödenen yalnızca giderde, havalenin yanında durur', async () => {
    await show({ type: 'EXPENSE' });
    expect(choices('Nereden ödendi')).toEqual(['Kasadan nakit', 'Kredi kartı', 'Havale', 'Bankadan ödenen']);
  });

  test('satışta bankadan ödenen sunulmaz', async () => {
    await show({ type: 'SALE' });
    expect(choices('Nasıl ödendi')).toEqual(['Nakit', 'Kredi kartı', 'Havale', 'Taksitli']);
  });

  test('bankadan ödenen gider bankası ve mağazasıyla, kasasız gönderilir', async () => {
    await show({ type: 'EXPENSE', branchId: 2 });
    write('Tutar (₺)', '640');
    pick('Kira');
    pick('Bankadan ödenen');
    expect(screen.queryByLabelText(REGISTER)).not.toBeInTheDocument();
    await press('Kaydet');
    expect(screen.getByText('Bankayı seçin.')).toBeInTheDocument();
    pick('Ziraat Bankası');
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ method: 'BANK', bankId: 5, branchId: 2 })]);
    expect(sent()[0]).not.toHaveProperty('registerId');
  });

  test('gider türü sorulur, pasif tür seçilemez, türsüz kaydedilmez', async () => {
    await show({ type: 'EXPENSE', branchId: 2 });
    expect(choices('Ne için')).toEqual(['Kira']);
    write('Tutar (₺)', '640');
    await press('Kaydet');
    expect(screen.getByText('Giderin ne için olduğunu seçin.')).toBeInTheDocument();
    pick('Kira');
    write('Açıklama (isteğe bağlı)', ' Ocak ');
    await press('Kaydet');
    expect(sent()).toEqual([
      expect.objectContaining({ type: 'EXPENSE', categoryId: 8, bankId: null, description: 'Ocak' }),
    ]);
    expect(screen.getByText('Gider eklendi.')).toBeInTheDocument();
  });

  test('hiç etkin banka yoksa ne yapılacağı söylenir', async () => {
    as({ admin: false });
    ledgerApi.setup.mockResolvedValue({ branches: [CARSI], banks: [], categories: [] });
    await show();
    pick('Kredi kartı');
    expect(screen.getByText('Henüz banka yok. Yöneticinizden eklemesini isteyin.')).toBeInTheDocument();
  });
});

describe('kasa seçimi', () => {
  test('birden fazla kasa varsa seçim ister', async () => {
    await show();
    expect(field(REGISTER)).toHaveValue('');
    write('Tutar (₺)', '100');
    await press('Kaydet');
    expect(screen.getByText('Kasayı seçin.')).toBeInTheDocument();
    expect(sent()).toEqual([]);
  });

  test('kaydedilen kasa kişinin adına hatırlanır, başkasına önerilmez', async () => {
    await show();
    write('Tutar (₺)', '100');
    write(REGISTER, '12');
    await press('Kaydet');
    await press('Yeniden aç');
    expect(field(REGISTER)).toHaveValue('12');
    await press('Vazgeç');
    localStorage.setItem('auth_user', 'mehmet');
    await press('Yeniden aç');
    expect(field(REGISTER)).toHaveValue('');
  });

  // Aksi hâlde ekranda listenin ilk kasası görünür, satış ise başka mağazaya yazılır.
  test('hatırlanan kasa seçili mağazanın değilse yok sayılır', async () => {
    localStorage.setItem(LAST_REGISTER, '21');
    await show({ branchId: 1 });
    expect(options(REGISTER)).toEqual(['Kasa seçin', 'Merkez, Ana Kasa', 'Merkez, Aksesuar Kasası']);
    expect(field(REGISTER)).toHaveValue('');
  });

  test('bozuk ya da erişilemeyen tarayıcı deposu pencereyi bozmaz', async () => {
    localStorage.setItem(LAST_REGISTER, '{bozuk');
    await show({ branchId: 2 });
    expect(field(REGISTER)).toHaveValue('21');
    write('Tutar (₺)', '100');
    const blocked = jest.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('QuotaExceeded');
    });
    await press('Kaydet');
    blocked.mockRestore();
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('yalnızca kayıt girilebilen etkin kasalar sunulur', async () => {
    as({ admin: false });
    setupOf(
      branch(1, 'Merkez', 'VIEW', [register(11, 'Ana Kasa')]),
      branch(2, 'Çarşı', 'RECORD', [register(21, 'Şube'), register(22, 'Eski', { active: false })]),
      branch(3, 'Kapanan', 'MANAGE', [register(31, 'Kasa')], { active: false }),
      branch(4, 'Yeni', 'MANAGE', [
        register(41, 'Açılmadı', { openingDate: '2026-12-29' }),
        register(42, 'Açık'),
      ])
    );
    await show();
    expect(options(REGISTER)).toEqual(['Kasa seçin', 'Çarşı, Şube', 'Yeni, Açık']);
  });

  test('geçmiş günde yalnızca yönetilen mağazanın kasaları sunulur', async () => {
    as({ admin: false });
    await show({ date: '2026-12-20' });
    expect(options(REGISTER)).toEqual(['Kasa seçin', 'Merkez, Ana Kasa', 'Merkez, Aksesuar Kasası']);
    expect(screen.getByText('Bugüne değil, seçilen geçmiş güne yazılır.')).toBeInTheDocument();
  });
});

describe('günü kapanmış kasa', () => {
  const closedDay = { date: TODAY, registerIds: [11] };
  const CLOSED = 'Merkez, Ana Kasa (gün kapalı)';
  const option = (name) => within(field(REGISTER)).getByRole('option', { name });

  test('işaretlidir, seçilemez ve hatırlanmış olsa da önerilmez', async () => {
    localStorage.setItem(LAST_REGISTER, '11');
    await show({ closedDay });
    expect(option(CLOSED)).toBeDisabled();
    expect(option('Merkez, Aksesuar Kasası')).toBeEnabled();
    expect(field(REGISTER)).toHaveValue('');
  });

  test('açık kalan tek kasa seçili gelir', async () => {
    await show({ closedDay, branchId: 1 });
    expect(field(REGISTER)).toHaveValue('12');
  });

  test('pencerede başka gün seçilince kapanış o güne uygulanmaz, geri dönülünce uyarır', async () => {
    await show({ closedDay });
    write('Tutar (₺)', '100');
    write('Tarih', '2026-12-27');
    expect(option('Merkez, Ana Kasa')).toBeEnabled();
    write(REGISTER, '11');
    write('Tarih', TODAY);
    await press('Kaydet');
    expect(screen.getByText('Bu kasanın günü kapalı. Başka bir kasa ya da gün seçin.')).toBeInTheDocument();
    expect(sent()).toEqual([]);
  });
});

describe('kartla ve havaleyle ödenen kaydın kasası yoktur', () => {
  test.each(['Kredi kartı', 'Havale'])(
    '%s seçilince yalnızca mağaza sorulur ve gönderilir',
    async (method) => {
      await show();
      expect(field(REGISTER)).toBeInTheDocument();
      pick(method);
      expect(screen.queryByLabelText(REGISTER)).not.toBeInTheDocument();
      write('Tutar (₺)', '100');
      pick('Ziraat Bankası');
      await press('Kaydet');
      expect(screen.getByText('Mağazayı seçin.')).toBeInTheDocument();
      expect(sent()).toEqual([]);
      write('Mağaza', '2');
      await press('Kaydet');
      expect(sent()[0].branchId).toBe(2);
      expect(sent()[0]).not.toHaveProperty('registerId');
    }
  );

  test('kasaların günü kapalıyken pencere kartla açılır ve kaydedilir', async () => {
    setupOf(CARSI);
    await show({ closedDay: { date: TODAY, registerIds: [21] } });
    expect(screen.getByRole('radio', { name: 'Kredi kartı' })).toBeChecked();
    write('Tutar (₺)', '100');
    pick('Ziraat Bankası');
    await press('Kaydet');
    expect(sent()[0]).toMatchObject({ method: 'CARD', branchId: 2 });
  });

  test('karta geçince mağaza, seçili kasanınkidir; son kullanılan değil', async () => {
    localStorage.setItem(LAST_REGISTER, '21');
    localStorage.setItem('gunluk_last_store:ayse', '1');
    await show();
    expect(field(REGISTER)).toHaveValue('21');
    pick('Kredi kartı');
    expect(field('Mağaza')).toHaveValue('2');
  });

  test('nakde çevrilince seçilen mağazanın kasası gelir', async () => {
    await show();
    pick('Kredi kartı');
    write('Mağaza', '2');
    pick('Nakit');
    expect(field(REGISTER)).toHaveValue('21');
  });
});

describe('kapalı günün kaydı', () => {
  const CLOSED = {
    ...SALE,
    method: 'CASH',
    bankId: null,
    bankName: null,
    registerId: 11,
    date: TODAY,
    dayClosed: true,
  };
  const closedDay = { date: TODAY, registerIds: [11] };
  const NOTE = /gün sonu farkı yeniden hesaplanır/;

  test('yöneten kişi düzeltir; farkın yeniden hesaplanacağı söylenir', async () => {
    await show({ entry: CLOSED, closedDay });
    expect(screen.getByText(NOTE)).toBeInTheDocument();
    write('Tutar (₺)', '500');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      40,
      expect.objectContaining({ amount: 500, registerId: 11 })
    );
  });

  test('silerken de söylenir; açık günün kaydında yazmaz', async () => {
    await show({ entry: CLOSED, closedDay });
    await press('Kaydı sil');
    expect(screen.getByText(NOTE)).toBeInTheDocument();
  });

  test('açık günün kaydında yazmaz', async () => {
    await show({ entry: { ...CLOSED, dayClosed: false } });
    expect(screen.queryByText(NOTE)).not.toBeInTheDocument();
  });
});

describe('kayıt, gösterilenden başka bir güne yazılınca', () => {
  test('bildirim günü söyler', async () => {
    await show({ branchId: 2, shownDate: '2026-12-29' });
    write('Tutar (₺)', '100');
    await press('Kaydet');
    expect(screen.getByText('Satış eklendi. 28 Aralık Pazartesi gününe yazıldı.')).toBeInTheDocument();
  });

  test('aynı güne yazılınca söylemez', async () => {
    await show({ branchId: 2, shownDate: TODAY });
    write('Tutar (₺)', '100');
    await press('Kaydet');
    expect(screen.getByText('Satış eklendi.')).toBeInTheDocument();
  });
});

describe('reddedilen işlemden sonra arkadaki gün yenilenir, yazılan durur', () => {
  const refuseWith = (call, code) => call.mockRejectedValueOnce(refused(409, code, 'Sunucunun sebebi.'));

  test.each(['LEDGER_001', 'LEDGER_003', 'VALIDATION_002'])('düzeltme, %s', async (code) => {
    await show({ entry: SALE });
    write('Tutar (₺)', '500');
    refuseWith(ledgerApi.updateEntry, code);
    await press('Kaydet');
    expect(onReload).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucunun sebebi.');
    expect(field('Tutar (₺)')).toHaveValue('500');
  });

  test('iptal', async () => {
    await show({ entry: SALE });
    await press('Kaydı sil');
    write('Silme sebebi', 'Mükerrer');
    refuseWith(ledgerApi.cancelEntry, 'LEDGER_003');
    await press('Sil');
    expect(onReload).toHaveBeenCalledTimes(1);
    expect(field('Silme sebebi')).toHaveValue('Mükerrer');
  });

  test.each([
    ['LEDGER_001', 1],
    ['VALIDATION_002', 0],
  ])('yeni kayıt, %s: %p kez', async (code, times) => {
    await show({ branchId: 2 });
    write('Tutar (₺)', '100');
    refuseWith(ledgerApi.createEntry, code);
    await press('Kaydet');
    expect(onReload).toHaveBeenCalledTimes(times);
    expect(field('Tutar (₺)')).toHaveValue('100');
  });
});

describe('tarih', () => {
  test('yalnızca seçilen kasanın mağazasını yöneten değiştirir', async () => {
    as({ admin: false });
    await show();
    write(REGISTER, '21');
    expect(field('Tarih')).toHaveValue(TODAY);
    expect(field('Tarih')).toBeDisabled();
    write(REGISTER, '11');
    expect(field('Tarih')).toBeEnabled();
    expect(field('Tarih')).toHaveAttribute('max', TODAY);
  });

  test('ileri tarih ve kasanın açılışından önceki gün gönderilmez', async () => {
    await show();
    write('Tutar (₺)', '100');
    write(REGISTER, '11');
    write('Tarih', '2026-12-29');
    await press('Kaydet');
    expect(screen.getByText('Bugünü ya da geçmiş bir günü seçin.')).toBeInTheDocument();
    write('Tarih', '2026-11-30');
    expect(
      screen.getByText('Kasa 01.12.2026 tarihinde açıldı. O günü ya da sonrasını seçin.')
    ).toBeInTheDocument();
    expect(sent()).toEqual([]);
  });

  test('gün pencere açıkken değişirse tarih yerinde kalır ve geçmiş güne yazılacağı söylenir', async () => {
    await show();
    write(REGISTER, '11');
    as({ admin: true, today: '2026-12-29' });
    await act(async () => void window.dispatchEvent(new Event('focus')));
    expect(field('Tarih')).toHaveValue(TODAY);
    expect(screen.getByText('Bugüne değil, seçilen geçmiş güne yazılır.')).toBeInTheDocument();
  });
});

describe('kayıtlı hareket', () => {
  test('eski kaydın tarihi korunur; sayfanın günü ya da bugün gönderilmez', async () => {
    await show({ entry: SALE });
    write('Açıklama (isteğe bağlı)', 'Koltuk');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(40, {
      type: 'SALE',
      method: 'CARD',
      date: '2026-12-20',
      amount: 14900,
      branchId: 1,
      bankId: 5,
      categoryId: null,
      description: 'Koltuk',
      expectedCommission: null,
      customerName: null,
      customerPhone: null,
      version: 3,
    });
  });

  test('karttan nakde düzeltilirken banka boşaltılır', async () => {
    await show({ entry: SALE });
    pick('Nakit');
    write(REGISTER, '11');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      40,
      expect.objectContaining({ method: 'CASH', bankId: null, registerId: 11 })
    );
  });

  test('düzeltme, hatırlanan kasayı değiştirmez', async () => {
    localStorage.setItem(LAST_REGISTER, '21');
    await show({ entry: SALE });
    await press('Kaydet');
    expect(localStorage.getItem(LAST_REGISTER)).toBe('21');
  });

  test('editable=false kayıtta alanlar kapalıdır ve lockReason görünür', async () => {
    const lockReason = 'Bu satışın parası bankadan yatmış. Önce banka ödemesini geri alın.';
    await show({ entry: { ...SALE, editable: false, lockReason } });
    expect(screen.getByText(lockReason)).toBeInTheDocument();
    ['Tutar (₺)', 'Tarih', 'Mağaza', 'Açıklama (isteğe bağlı)'].forEach((label) =>
      expect(field(label)).toBeDisabled()
    );
    screen.getAllByRole('radio').forEach((radio) => expect(radio).toBeDisabled());
    expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Kaydı sil' })).not.toBeInTheDocument();
  });

  test('eski kaydın pasif bankası seçeneklerde "(pasif)" ile durur', async () => {
    await show({ entry: { ...SALE, bankId: 7, bankName: 'Eski Banka' } });
    expect(choices('Hangi banka')).toEqual(['Ziraat Bankası', 'Eski Banka (pasif)']);
    expect(screen.getByRole('radio', { name: 'Eski Banka (pasif)' })).toBeChecked();
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(40, expect.objectContaining({ bankId: 7 }));
  });

  test('eski kaydın pasif gider türü ve kasası da yerinde durur', async () => {
    setupOf(
      branch(1, 'Merkez', 'MANAGE', [register(11, 'Ana Kasa', { active: false }), register(12, 'Yeni Kasa')])
    );
    await show({
      entry: { ...SALE, type: 'EXPENSE', method: 'CASH', bankId: null, registerId: 11, categoryId: 9 },
    });
    expect(choices('Ne için')).toEqual(['Kira', 'Eski Tür (pasif)']);
    expect(options(REGISTER)).toEqual(['Merkez, Ana Kasa (pasif)', 'Merkez, Yeni Kasa']);
    expect(field(REGISTER)).toHaveValue('11');
  });

  test('iptal sebep ister ve rakamlara etkisini söyler', async () => {
    await show({ entry: { ...SALE, method: 'CASH', bankId: null } });
    await press('Kaydı sil');
    expect(screen.getByRole('dialog', { name: 'Satışı sil' })).toHaveTextContent(
      '₺14.900,00 satış toplamından ve kasadaki nakitten düşer.'
    );
    await press('Sil');
    expect(ledgerApi.cancelEntry).not.toHaveBeenCalled();
    write('Silme sebebi', 'Mükerrer');
    await press('Sil');
    expect(ledgerApi.cancelEntry).toHaveBeenCalledWith(40, { reason: 'Mükerrer', version: 3 });
  });

  test('başkası değiştirdiyse kaydın kendi günü okunur, güncel hâli incelemeye açılır', async () => {
    await show({ entry: SALE });
    write('Tutar (₺)', '500');
    ledgerApi.updateEntry.mockRejectedValueOnce(refused(409, 'LEDGER_004', 'Değişti.'));
    ledgerApi.day.mockResolvedValue({
      income: [{ ...SALE, amount: 15000, version: 4 }],
      expenses: [],
      transfers: [],
    });
    await press('Kaydet');
    expect(ledgerApi.day).toHaveBeenCalledWith({ date: '2026-12-20' });
    expect(onReload).toHaveBeenCalledTimes(1);
    expect(field('Tutar (₺)')).toHaveValue('15.000,00');
    expect(ledgerApi.updateEntry).toHaveBeenCalledTimes(1);
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenLastCalledWith(40, expect.objectContaining({ version: 4 }));
  });

  test('kayıt artık günde yoksa pencere sebebi söyleyerek kapanır', async () => {
    await show({ entry: SALE });
    ledgerApi.updateEntry.mockRejectedValueOnce(refused(409, 'LEDGER_004', 'Değişti.'));
    ledgerApi.day.mockResolvedValue({ income: [], expenses: [], transfers: [] });
    await press('Kaydet');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.getByText(/artık listede yok/)).toBeInTheDocument();
  });
});

test('etiketler ve hatalar seçim kutularına bağlıdır', async () => {
  await show({ type: 'EXPENSE', branchId: 2 });
  await press('Kaydet');
  expect(group('Ne için')).toHaveAccessibleDescription('Giderin ne için olduğunu seçin.');
  expect(within(group('Nereden ödendi')).getAllByRole('radio')).toHaveLength(4);
});
