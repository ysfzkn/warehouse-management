import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import GunlukLayout from '../GunlukLayout';
import '../SetupPage'; // lazy sayfanın ilk derlenmesi ilk testin bekleme süresine girmesin
import { AdminToastProvider } from '../../../components/AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const register = (id, branchId, name, extra) => ({
  id,
  branchId,
  name,
  openingCash: 3500,
  openingDate: '2026-12-01',
  active: true,
  openingEditable: true,
  version: 2,
  ...extra,
});
const MERKEZ = {
  id: 1,
  name: 'Merkez',
  active: true,
  level: 'MANAGE',
  registers: [register(11, 1, 'Eski Kasa', { active: false }), register(12, 1, 'Ana Kasa')],
};
const CARSI = {
  id: 2,
  name: 'Çarşı',
  active: true,
  level: 'VIEW',
  registers: [register(21, 2, 'Şube Kasası')],
};
const SETUP = {
  branches: [MERKEZ, CARSI],
  banks: [
    { id: 5, name: 'Eski Banka', active: false },
    {
      id: 6,
      name: 'Ziraat Bankası',
      active: true,
      iban: 'TR330006100519786457841326',
      commissionRate: 1.99,
      openingBalance: -1250.5,
      openingDate: '2026-12-01',
    },
  ],
  categories: [{ id: 8, name: 'Kira', active: true }],
};

const as = (me) =>
  ledgerApi.me.mockResolvedValue({ admin: false, hasAccess: true, levels: {}, today: '2026-12-28', ...me });
const show = async () => {
  render(
    <MemoryRouter initialEntries={['/gunluk/magazalar']}>
      <AdminToastProvider>
        <GunlukLayout />
      </AdminToastProvider>
    </MemoryRouter>
  );
  // Yüklü makinede lazy sayfanın ilk çizimi varsayılan 1 saniyeyi aşabiliyor.
  await screen.findByRole('heading', { name: 'Mağazalar ve yetkiler' }, { timeout: 4000 });
  // Yetki tablosunun ve kasa nakdinin istekleri bitsin.
  await waitFor(() => expect(screen.queryByText('Yükleniyor…')).not.toBeInTheDocument());
};
const cashOf = (...registers) => ({ date: '2026-12-28', registers });
const button = (name) => screen.getByRole('button', { name });
const noButton = (name) => expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
const press = (name) => act(async () => void fireEvent.click(button(name)));
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const region = (name) => screen.getByRole('region', { name });
const refused = (status, errorCode, message) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });
// Sunucunun gerçek metni.
const STALE = 'Kayıt siz bakarken değiştirildi. Sayfayı yenileyip tekrar deneyin.';
const stale = () => refused(409, 'LEDGER_004', STALE);

beforeEach(() => {
  [
    'me',
    'setup',
    'day',
    'grants',
    'saveBranch',
    'saveRegister',
    'moveRegister',
    'saveBank',
    'saveCategory',
  ].forEach((name) => jest.spyOn(ledgerApi, name).mockResolvedValue({}));
  as({ admin: true });
  ledgerApi.setup.mockResolvedValue(SETUP);
  ledgerApi.day.mockResolvedValue(
    cashOf({ registerId: 12, balance: 12000 }, { registerId: 21, balance: 777 })
  );
  ledgerApi.grants.mockResolvedValue([{ userId: 10, username: 'ayse', levels: { 2: 'VIEW' } }]);
});

describe('yönetici', () => {
  test('mağazaları, bankaları, gider türlerini ve yetkileri görür; pasifler sonda ve işaretlidir', async () => {
    await show();
    const lines = (name) =>
      within(region(name))
        .getAllByRole('listitem')
        .map((li) => li.textContent);
    expect(lines('Merkez')).toEqual([
      'Ana KasaBugünkü nakit: ₺12.000,00TaşıDüzenle',
      'Eski Kasa (pasif)Düzenle',
    ]);
    expect(lines('Bankalar')).toEqual([
      'Ziraat BankasıTR33 0006 1005 1978 6457 8413 26Devreden alacak ekleDüzenle',
      'Eski Banka (pasif)Düzenle',
    ]);
    expect(lines('Gider türleri')).toEqual(['KiraDüzenle']);
    expect(await screen.findByLabelText('ayse, Çarşı')).toHaveValue('VIEW');
  });

  test('ilk kurulumda ekran "Mağaza ekle" ile başlar', async () => {
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [] });
    await show();
    expect(screen.queryByRole('region')).not.toBeInTheDocument();
    await press('Mağaza ekle');
    write('Mağaza adı', ' Merkez ');
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [{ ...MERKEZ, registers: [] }] });
    await press('Kaydet');
    expect(ledgerApi.saveBranch).toHaveBeenCalledWith({ name: 'Merkez' });
    expect(within(region('Merkez')).getByText(/Henüz kasa yok/)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  // İlk mağaza arkada gelince ekran değişir; açık pencere aynı kalmalı.
  test('ilk mağaza yüklenirken açık pencere, yazılanlar ve hatası yerinde kalır', async () => {
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [] });
    await show();
    await press('Mağaza ekle');
    write('Mağaza adı', 'Çarşı');
    ledgerApi.saveBranch.mockRejectedValue(new Error('Network Error'));
    await press('Kaydet');
    const dialog = screen.getByRole('dialog');
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [MERKEZ] });
    await act(async () => void window.dispatchEvent(new Event('focus')));
    expect(region('Merkez')).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toBe(dialog);
    expect(field('Mağaza adı')).toHaveValue('Çarşı');
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
  });

  test('arkadan başka bir pencere açılırsa yazılanlar ona taşınmaz', async () => {
    await show();
    await press('Banka ekle');
    write('Banka adı', 'Garanti');
    await press('Gider türü ekle');
    expect(field('Gider türü adı')).toHaveValue('');
  });

  test('adı boş bırakılan kaydedilmez, sunucunun reddi pencerede görünür', async () => {
    await show();
    await press('Banka ekle');
    await press('Kaydet');
    expect(field('Banka adı')).toBeInvalid();
    expect(ledgerApi.saveBank).not.toHaveBeenCalled();
    write('Banka adı', 'ZİRAAT BANKASI');
    ledgerApi.saveBank.mockRejectedValue(refused(409, 'ECOM_001', 'Bu ad zaten kullanılıyor.'));
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('Bu ad zaten kullanılıyor.');
    expect(field('Banka adı')).toHaveValue('ZİRAAT BANKASI');
  });

  test('gider türünün adı düzeltilirken etkinliği gönderilmez', async () => {
    await show();
    await press('Düzenle: Kira');
    write('Gider türü adı', 'Kira ve aidat');
    await press('Kaydet');
    expect(ledgerApi.saveCategory).toHaveBeenCalledWith({ id: 8, name: 'Kira ve aidat' });
  });

  test('pasife almak onay ister, vazgeçilebilir', async () => {
    await show();
    await press('Düzenle: Ziraat Bankası');
    await press('Pasife al');
    expect(ledgerApi.saveBank).not.toHaveBeenCalled();
    expect(screen.getByRole('dialog', { name: 'Ziraat Bankası pasife alınsın mı?' })).toHaveTextContent(
      'Yeni kayıtlarda seçilemez.'
    );
    await press('Vazgeç');
    expect(field('Banka adı')).toHaveValue('Ziraat Bankası');
    await press('Pasife al');
    await press('Pasife al');
    expect(ledgerApi.saveBank).toHaveBeenCalledWith({
      id: 6,
      name: 'Ziraat Bankası',
      active: false,
      iban: 'TR330006100519786457841326',
      commissionRate: 1.99,
      openingBalance: -1250.5,
      openingDate: '2026-12-01',
    });
  });

  test('pasif olan yeniden etkinleştirilir', async () => {
    await show();
    await press('Düzenle: Eski Banka');
    await press('Yeniden etkinleştir');
    expect(ledgerApi.saveBank).toHaveBeenCalledWith({
      id: 5,
      name: 'Eski Banka',
      active: true,
      iban: null,
      commissionRate: null,
      openingBalance: null,
      openingDate: null,
    });
  });

  describe('banka penceresi', () => {
    const IBAN = 'IBAN (isteğe bağlı)';
    const RATE = 'Kart kesintisi oranı (%, isteğe bağlı)';
    const BALANCE = 'Başlangıç bakiyesi (₺, isteğe bağlı)';
    const DAY = 'Bakiyenin tarihi';
    const sent = () => ledgerApi.saveBank.mock.calls.at(-1)[0];
    const open = async (name = 'Düzenle: Ziraat Bankası') => {
      await show();
      await press(name);
    };

    // PUT bütün alanları yazar: gönderilmeyen alan silinirdi.
    test('yalnızca adı değişse de öteki alanlar aynen gider', async () => {
      await open();
      expect([IBAN, RATE, BALANCE, DAY].map((label) => field(label).value)).toEqual([
        'TR33 0006 1005 1978 6457 8413 26',
        '1,99',
        '-1.250,50',
        '2026-12-01',
      ]);
      write('Banka adı', 'Ziraat');
      await press('Kaydet');
      expect(sent()).toEqual({
        id: 6,
        name: 'Ziraat',
        iban: 'TR330006100519786457841326',
        commissionRate: 1.99,
        openingBalance: -1250.5,
        openingDate: '2026-12-01',
      });
    });

    test('boş bırakılan alanlar null gider', async () => {
      await open('Banka ekle');
      write('Banka adı', 'Garanti');
      await press('Kaydet');
      expect(sent()).toEqual({
        name: 'Garanti',
        iban: null,
        commissionRate: null,
        openingBalance: null,
        openingDate: null,
      });
    });

    test('IBAN yazılırken gruplanır, yanlışı alandan çıkınca söylenir', async () => {
      await open('Banka ekle');
      write(IBAN, 'tr3300061');
      expect(field(IBAN)).toHaveValue('TR33 0006 1');
      expect(field(IBAN)).toBeValid();
      fireEvent.blur(field(IBAN));
      expect(
        screen.getByText('IBAN, TR ile birlikte 26 karakterdir; 9 karakter yazdınız.')
      ).toBeInTheDocument();
      write(IBAN, 'TR330006100519786457841327');
      expect(screen.getByText(/bir hanesi yanlış olabilir/)).toBeInTheDocument();
      write(IBAN, 'TR330006100519786457841326');
      expect(field(IBAN)).not.toHaveAttribute('aria-invalid');
    });

    test('IBAN ortadan düzeltilirken imleç yerinde kalır', async () => {
      await open();
      const input = field(IBAN);
      input.focus();
      // "0006" grubundaki ilk rakam silindi, imleç silinen yerde.
      const setValue = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
      setValue.call(input, 'TR33 006 1005 1978 6457 8413 26');
      input.setSelectionRange(6, 6);
      fireEvent.input(input);
      expect(input).toHaveValue('TR33 0061 0051 9786 4578 4132 6');
      expect(input.selectionStart).toBe(6);
    });

    test.each([
      [RATE, '51', /Oranı 0 ile 50 arasında yazın/],
      [RATE, 'iki', /Oranı 0 ile 50 arasında yazın/],
      [BALANCE, '1.25,5', 'Bakiyeyi sayı olarak yazın, örneğin 1.250,50.'],
      [BALANCE, '', 'Bakiyeyi yazın ya da tarihini silin.'],
      [DAY, '', 'Bakiyenin hangi güne ait olduğunu seçin.'],
      [DAY, '2026-12-29', 'Bugünü ya da geçmiş bir günü seçin.'],
    ])('%s "%s" iken kaydedilmez, sebebi yazar', async (label, value, reason) => {
      await open();
      write(label, value);
      await press('Kaydet');
      expect(screen.getByText(reason)).toBeInTheDocument();
      expect(ledgerApi.saveBank).not.toHaveBeenCalled();
    });

    test('bakiye ve tarihi birlikte silinebilir', async () => {
      await open();
      write(BALANCE, '');
      write(DAY, '');
      await press('Kaydet');
      expect(sent()).toMatchObject({ openingBalance: null, openingDate: null, commissionRate: 1.99 });
    });
  });

  test('pasif mağazaya kasa eklenmez', async () => {
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [{ ...MERKEZ, active: false }] });
    await show();
    noButton('Kasa ekle: Merkez');
    expect(region('Merkez (pasif)')).toBeInTheDocument();
  });

  test('devreden alacak yalnızca etkin bankaya, o banka seçili olarak eklenir', async () => {
    await show();
    noButton('Devreden alacak ekle: Eski Banka');
    await press('Devreden alacak ekle: Ziraat Bankası');
    expect(field('Banka')).toHaveValue('6');
  });

  // Kayıttan sonraki yenileme, sekmeye dönüşteki yenileme gibi açık işi bozmamalı.
  test('arkadaki yenileme açık penceredeki yazıyı ve yetki tablosunu bozmaz', async () => {
    await show();
    await screen.findByLabelText('ayse, Merkez');
    await press('Mağaza ekle');
    write('Mağaza adı', 'Yeni');
    ledgerApi.setup.mockResolvedValue({ ...SETUP, categories: [] });
    await act(async () => void window.dispatchEvent(new Event('focus')));
    expect(field('Mağaza adı')).toHaveValue('Yeni');
    expect(ledgerApi.grants).toHaveBeenCalledTimes(1);
  });

  test('kayıttan sonra liste yenilenemezse bu söylenir', async () => {
    await show();
    await press('Banka ekle');
    write('Banka adı', 'Garanti');
    ledgerApi.setup.mockRejectedValue(new Error('Network Error'));
    await press('Kaydet');
    expect(await screen.findByText(/Kaydedildi ama liste yenilenemedi/)).toBeInTheDocument();
    expect(region('Merkez')).toBeInTheDocument();
  });

  test('yanıtı kaybolan eklemede pencere kapatılınca liste yenilenir', async () => {
    await show();
    await press('Banka ekle');
    write('Banka adı', 'Garanti');
    ledgerApi.saveBank.mockRejectedValue(new Error('Network Error'));
    await press('Kaydet');
    ledgerApi.setup.mockClear();
    await press('Vazgeç');
    expect(ledgerApi.setup).toHaveBeenCalledTimes(1);
  });
});

describe('mağazayı yöneten kişi', () => {
  test('yalnızca yönettiği mağazayı görür ve yalnızca kasa ekler', async () => {
    as({ levels: { 1: 'MANAGE', 2: 'VIEW' } });
    await show();
    expect(screen.getAllByRole('region')).toEqual([region('Merkez')]);
    // Yanıt, yalnızca görebildiği Çarşı'nın kasasını da taşır; bu ekranda yeri yoktur.
    expect(await within(region('Merkez')).findByText('₺12.000,00')).toBeInTheDocument();
    expect(screen.queryByText('₺777,00')).not.toBeInTheDocument();
    expect(screen.getAllByRole('button')).toEqual([button('Kasa ekle: Merkez')]);
    expect(ledgerApi.grants).not.toHaveBeenCalled();
  });
});

describe('kasalardaki bugünkü nakit', () => {
  const merkez = () => within(region('Merkez'));
  const refresh = async () => {
    ledgerApi.setup.mockResolvedValue({ ...SETUP });
    await act(async () => void window.dispatchEvent(new Event('focus')));
  };

  test('bütün kasalar için tek istekle, sunucunun bugünüyle sorulur', async () => {
    await show();
    expect(await merkez().findByText('₺12.000,00')).toBeInTheDocument();
    expect(ledgerApi.day.mock.calls).toEqual([[{ date: '2026-12-28' }]]);
  });

  test('beklerken sıfır gösterilmez, sayfa kullanılır', async () => {
    ledgerApi.day.mockReturnValue(new Promise(() => {}));
    await show();
    expect(merkez().getByText('yükleniyor…')).toBeInTheDocument();
    expect(screen.queryByText(/₺/)).not.toBeInTheDocument();
    await press('Kasa ekle: Merkez');
    expect(field('Kasa adı')).toBeEnabled();
  });

  test('alınamazsa sessizce söylenir ve yeniden denenir', async () => {
    ledgerApi.day.mockRejectedValueOnce(new Error('Network Error'));
    await show();
    expect(await merkez().findByText('alınamadı')).toBeInTheDocument();
    expect(screen.queryByText(/₺/)).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await press('Yeniden dene');
    expect(await merkez().findByText('₺12.000,00')).toBeInTheDocument();
    noButton('Yeniden dene');
  });

  test('yanıtta olmayan kasanın açılış tarihi görünür', async () => {
    ledgerApi.day.mockResolvedValue(cashOf());
    await show();
    expect(await merkez().findByText('Açılış 01.12.2026')).toBeInTheDocument();
  });

  test('kayıttan sonra yenilenir', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    ledgerApi.setup.mockResolvedValue({ ...SETUP });
    ledgerApi.day.mockResolvedValue(cashOf({ registerId: 12, balance: 12500 }));
    await press('Kaydet');
    expect(await merkez().findByText('₺12.500,00')).toBeInTheDocument();
  });

  test('yeni kasa, kendi nakdi gelene kadar açılış tarihiyle değil beklemede görünür', async () => {
    await show();
    expect(await merkez().findByText('₺12.000,00')).toBeInTheDocument();
    ledgerApi.day.mockReturnValue(new Promise(() => {}));
    const registers = [...MERKEZ.registers, register(13, 1, 'Yeni Kasa')];
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [{ ...MERKEZ, registers }] });
    await act(async () => void window.dispatchEvent(new Event('focus')));
    expect(merkez().getByText('yükleniyor…')).toBeInTheDocument();
    expect(merkez().getByText('₺12.000,00')).toBeInTheDocument();
  });

  test('yenileme başarısızsa eskimiş tutar doğruymuş gibi durmaz', async () => {
    await show();
    expect(await merkez().findByText('₺12.000,00')).toBeInTheDocument();
    ledgerApi.day.mockRejectedValue(new Error('Network Error'));
    await refresh();
    expect(await merkez().findByText('alınamadı')).toBeInTheDocument();
    expect(screen.queryByText('₺12.000,00')).not.toBeInTheDocument();
  });

  test('geç gelen eski yanıt yenisinin üstüne yazmaz', async () => {
    let old;
    ledgerApi.day.mockReturnValueOnce(new Promise((resolve) => (old = resolve)));
    await show();
    await refresh();
    expect(await merkez().findByText('₺12.000,00')).toBeInTheDocument();
    await act(async () => old(cashOf({ registerId: 12, balance: 1 })));
    expect(merkez().getByText('₺12.000,00')).toBeInTheDocument();
  });

  test('etkin kasa yoksa sorulmaz', async () => {
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [{ ...MERKEZ, registers: [] }] });
    await show();
    expect(ledgerApi.day).not.toHaveBeenCalled();
  });
});

describe('kasayı taşıma', () => {
  const choose = (name) => fireEvent.click(screen.getByRole('radio', { name }));
  const open = async () => {
    await show();
    await press('Taşı: Ana Kasa');
  };

  test('eski kayıtların yeri hazır seçili gelmez, seçilmeden taşınmaz', async () => {
    await open();
    expect(field('Hangi mağazaya')).toHaveDisplayValue('Çarşı');
    expect(field('Yeni mağazadaki adı')).toHaveValue('Ana Kasa');
    expect(screen.getByRole('dialog')).toHaveTextContent('içinde ₺12.000,00 var');
    await press('Kasayı taşı');
    expect(screen.getByText('Eski kayıtların nerede görüneceğini seçin.')).toBeInTheDocument();
    expect(ledgerApi.moveRegister).not.toHaveBeenCalled();
  });

  test.each([
    ['Eski mağazada kalsın', true, 'Eski mağazadaki kasa pasife alınır'],
    ['Yeni mağazaya geçsin', false, 'İki mağazanın geçmiş günlerdeki toplamları değişir'],
  ])('%s: sonucu yazılır, seçilen gönderilir, liste yenilenir', async (choice, keepHistory, outcome) => {
    await open();
    choose(choice);
    expect(screen.getByRole('dialog')).toHaveTextContent(outcome);
    write('Yeni mağazadaki adı', ' Ön Kasa ');
    const asked = ledgerApi.setup.mock.calls.length;
    await press('Kasayı taşı');
    expect(ledgerApi.moveRegister).toHaveBeenCalledWith(12, {
      branchId: 2,
      name: 'Ön Kasa',
      keepHistory,
      version: 2,
    });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(ledgerApi.setup.mock.calls.length).toBeGreaterThan(asked);
  });

  test('gidilen mağazada o adda kasa varsa hemen söylenir', async () => {
    await open();
    choose('Eski mağazada kalsın');
    write('Yeni mağazadaki adı', 'ŞUBE KASASI');
    expect(screen.getByText(/Yeni mağazada bu adda bir kasa var/)).toBeInTheDocument();
    await press('Kasayı taşı');
    expect(ledgerApi.moveRegister).not.toHaveBeenCalled();
  });

  test('sunucunun reddi pencerede görünür; değişmiş kasa yeni sürümüyle gönderilir', async () => {
    await open();
    choose('Eski mağazada kalsın');
    ledgerApi.moveRegister.mockRejectedValueOnce(refused(400, 'VALIDATION_002', 'Kasanın bugünü kapalı.'));
    await press('Kasayı taşı');
    expect(screen.getByRole('alert')).toHaveTextContent('Kasanın bugünü kapalı.');
    ledgerApi.moveRegister.mockRejectedValueOnce(stale());
    ledgerApi.setup.mockResolvedValue({
      ...SETUP,
      branches: [{ ...MERKEZ, registers: [register(12, 1, 'Ana Kasa', { version: 3 })] }, CARSI],
    });
    await press('Kasayı taşı');
    expect(screen.getByRole('alert')).toHaveTextContent('kontrol edip yeniden taşıyın');
    await press('Kasayı taşı');
    expect(ledgerApi.moveRegister).toHaveBeenLastCalledWith(12, expect.objectContaining({ version: 3 }));
  });

  test('gidecek başka etkin mağaza yoksa ve yönetici olmayanda düğme yoktur', async () => {
    ledgerApi.setup.mockResolvedValue({ ...SETUP, branches: [MERKEZ, { ...CARSI, active: false }] });
    await show();
    noButton('Taşı: Ana Kasa');
    expect(button('Taşı: Şube Kasası')).toBeInTheDocument();
  });
});

describe('kasa penceresi', () => {
  test('boş açılış nakdi sıfırdır, tarih sunucunun bugünüdür', async () => {
    as({ levels: { 1: 'MANAGE' } });
    await show();
    await press('Kasa ekle: Merkez');
    expect(field('Açılış tarihi')).toHaveAttribute('max', '2026-12-28');
    write('Kasa adı', 'Aksesuar Kasası');
    await press('Kaydet');
    expect(ledgerApi.saveRegister).toHaveBeenCalledWith({
      branchId: 1,
      name: 'Aksesuar Kasası',
      openingCash: 0,
      openingDate: '2026-12-28',
    });
  });

  test('okunamayan açılış nakdi gönderilmez', async () => {
    await show();
    await press('Kasa ekle: Merkez');
    write('Kasa adı', 'Yeni');
    write('Açılış nakdi (₺)', '1.25,50');
    await press('Kaydet');
    expect(field('Açılış nakdi (₺)')).toBeInvalid();
    expect(ledgerApi.saveRegister).not.toHaveBeenCalled();
  });

  test('düzeltme sürümü ve açılış değerlerini taşır', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    write('Açılış nakdi (₺)', '4.000,50');
    await press('Kaydet');
    expect(ledgerApi.saveRegister).toHaveBeenCalledWith({
      id: 12,
      name: 'Ana Kasa',
      openingCash: 4000.5,
      openingDate: '2026-12-01',
      version: 2,
    });
  });

  test('düzeltirken silinen açılış nakdi sessizce sıfır sayılmaz', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    write('Açılış nakdi (₺)', '');
    await press('Kaydet');
    expect(field('Açılış nakdi (₺)')).toBeInvalid();
    expect(ledgerApi.saveRegister).not.toHaveBeenCalled();
  });

  test('ilk kapanıştan sonra yalnızca adı değişir', async () => {
    ledgerApi.setup.mockResolvedValue({
      ...SETUP,
      branches: [{ ...MERKEZ, registers: [register(12, 1, 'Ana Kasa', { openingEditable: false })] }],
    });
    await show();
    await press('Düzenle: Ana Kasa');
    expect(field('Açılış nakdi (₺)')).toBeDisabled();
    expect(field('Açılış tarihi')).toBeDisabled();
    write('Kasa adı', 'Büyük Kasa');
    await press('Kaydet');
    expect(ledgerApi.saveRegister).toHaveBeenCalledWith(
      expect.objectContaining({ name: 'Büyük Kasa', openingCash: 3500, openingDate: '2026-12-01' })
    );
  });

  test('içinde nakit olan kasa pasife alınamazsa sebep onay penceresinde görünür', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    await press('Pasife al');
    ledgerApi.saveRegister.mockRejectedValue(
      refused(400, 'VALIDATION_002', 'İçinde nakit olan kasa pasife alınamaz.')
    );
    await press('Pasife al');
    expect(ledgerApi.saveRegister).toHaveBeenCalledWith({
      id: 12,
      name: 'Ana Kasa',
      openingCash: 3500,
      openingDate: '2026-12-01',
      active: false,
      version: 2,
    });
    expect(within(screen.getByRole('dialog')).getByRole('alert')).toHaveTextContent(
      'İçinde nakit olan kasa pasife alınamaz.'
    );
  });

  test('başkası değiştirdiyse güncel değerler ve sürüm yüklenir, kendiliğinden gönderilmez', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    write('Kasa adı', 'Benim adım');
    ledgerApi.saveRegister.mockRejectedValueOnce(stale());
    ledgerApi.setup.mockResolvedValue({
      ...SETUP,
      branches: [{ ...MERKEZ, registers: [register(12, 1, 'Onun adı', { openingCash: 100, version: 3 })] }],
    });
    await press('Kaydet');
    expect(screen.getByRole('alert').textContent).toBe(
      'Bu kayıt siz açtıktan sonra değişti. Güncel hâli yüklendi, kontrol edip yeniden kaydedin.'
    );
    expect(field('Kasa adı')).toHaveValue('Onun adı');
    expect(field('Açılış nakdi (₺)')).toHaveValue('100,00');
    expect(ledgerApi.saveRegister).toHaveBeenCalledTimes(1);
    await press('Kaydet');
    await waitFor(() =>
      expect(ledgerApi.saveRegister).toHaveBeenLastCalledWith(expect.objectContaining({ version: 3 }))
    );
  });

  test('pasife alırken değişmişse güncel hâli gösterilir, yeniden pasife alması söylenir', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    await press('Pasife al');
    ledgerApi.saveRegister.mockRejectedValueOnce(stale());
    await press('Pasife al');
    expect(screen.getByRole('alert').textContent).toBe(
      'Bu kayıt siz açtıktan sonra değişti. Güncel hâli yüklendi. Hâlâ gerekiyorsa yeniden pasife alın.'
    );
    expect(field('Kasa adı')).toHaveValue('Ana Kasa');
  });

  test('güncel hâli alınamazsa sunucunun söylediği ve yazılanlar kalır', async () => {
    await show();
    await press('Düzenle: Ana Kasa');
    write('Kasa adı', 'Benim adım');
    ledgerApi.saveRegister.mockRejectedValueOnce(stale());
    ledgerApi.setup.mockRejectedValue(new Error('Network Error'));
    await press('Kaydet');
    expect(screen.getByRole('alert').textContent).toBe(STALE);
    expect(field('Kasa adı')).toHaveValue('Benim adım');
  });
});

describe('kaydedilmemiş değişiklik varken', () => {
  const HINT = 'Önce yazdığınız değişikliği kaydedin.';

  test.each([
    ['Düzenle: Eski Banka', 'Banka adı', 'Eski Banka', 'Yeniden etkinleştir'],
    ['Düzenle: Ziraat Bankası', 'Banka adı', 'Ziraat Bankası', 'Pasife al'],
    ['Düzenle: Ana Kasa', 'Açılış nakdi (₺)', '3.500,00', 'Pasife al'],
    ['Düzenle: Eski Kasa', 'Açılış tarihi', '2026-12-01', 'Yeniden etkinleştir'],
  ])('%s: etkinlik değiştirilemez, sebebi yazar', async (opener, label, stored, action) => {
    await show();
    await press(opener);
    expect(button(action)).toBeEnabled();
    write(label, label === 'Açılış tarihi' ? '2026-12-02' : '45');
    expect(button(action)).toBeDisabled();
    expect(screen.getByText(HINT)).toBeInTheDocument();
    write(label, stored);
    expect(button(action)).toBeEnabled();
    expect(screen.queryByText(HINT)).not.toBeInTheDocument();
  });
});
