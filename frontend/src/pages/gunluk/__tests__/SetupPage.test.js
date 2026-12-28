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
    { id: 6, name: 'Ziraat Bankası', active: true },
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
  await screen.findByRole('heading', { name: 'Mağazalar ve yetkiler' });
  // Yetki tablosunun isteği bitsin.
  await waitFor(() => expect(screen.queryByText('Yükleniyor…')).not.toBeInTheDocument());
};
const button = (name) => screen.getByRole('button', { name });
const noButton = (name) => expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
const press = (name) => act(async () => void fireEvent.click(button(name)));
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const region = (name) => screen.getByRole('region', { name });
const refused = (status, errorCode, message) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });

beforeEach(() => {
  ['me', 'setup', 'grants', 'saveBranch', 'saveRegister', 'saveBank', 'saveCategory'].forEach((name) =>
    jest.spyOn(ledgerApi, name).mockResolvedValue({})
  );
  as({ admin: true });
  ledgerApi.setup.mockResolvedValue(SETUP);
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
      'Ana KasaAçılış nakdi ₺3.500,00, 01.12.2026Düzenle',
      'Eski Kasa (pasif)Açılış nakdi ₺3.500,00, 01.12.2026Düzenle',
    ]);
    expect(lines('Bankalar')).toEqual([
      'Ziraat BankasıDevreden alacak ekleDüzenle',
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
    expect(ledgerApi.saveBank).toHaveBeenCalledWith({ id: 6, name: 'Ziraat Bankası', active: false });
  });

  test('pasif olan yeniden etkinleştirilir', async () => {
    await show();
    await press('Düzenle: Eski Banka');
    await press('Yeniden etkinleştir');
    expect(ledgerApi.saveBank).toHaveBeenCalledWith({ id: 5, name: 'Eski Banka', active: true });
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
    expect(screen.getAllByRole('button')).toEqual([button('Kasa ekle: Merkez')]);
    expect(ledgerApi.grants).not.toHaveBeenCalled();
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
    ledgerApi.saveRegister.mockRejectedValueOnce(
      refused(409, 'LEDGER_004', 'Kayıt siz bakarken değiştirildi.')
    );
    ledgerApi.setup.mockResolvedValue({
      ...SETUP,
      branches: [{ ...MERKEZ, registers: [register(12, 1, 'Onun adı', { openingCash: 100, version: 3 })] }],
    });
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('Kayıt siz bakarken değiştirildi.');
    expect(field('Kasa adı')).toHaveValue('Onun adı');
    expect(field('Açılış nakdi (₺)')).toHaveValue('100,00');
    expect(ledgerApi.saveRegister).toHaveBeenCalledTimes(1);
    await press('Kaydet');
    await waitFor(() =>
      expect(ledgerApi.saveRegister).toHaveBeenLastCalledWith(expect.objectContaining({ version: 3 }))
    );
  });
});
