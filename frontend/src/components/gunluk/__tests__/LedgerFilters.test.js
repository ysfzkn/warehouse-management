import React, { useState } from 'react';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import LedgerFilters from '../LedgerFilters';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const register = (id, name, active = true) => ({ id, name, openingDate: '2026-12-01', active });
const SETUP = {
  branches: [
    { id: 1, name: 'Merkez', active: true, level: 'VIEW', registers: [register(11, 'Ana Kasa')] },
    { id: 2, name: 'Çarşı', active: true, level: 'VIEW', registers: [register(21, 'Şube Kasası', false)] },
  ],
  banks: [
    { id: 4, name: 'Eski Banka', active: false },
    { id: 5, name: 'Ziraat Bankası', active: true },
  ],
  categories: [{ id: 8, name: 'Yemek', active: true }],
};
const onChange = jest.fn();
let setValue;
function Page({ start }) {
  const [value, set] = useState(start);
  setValue = set;
  return (
    useLedgerSetup().setup && (
      <LedgerFilters
        value={value}
        onChange={(next, options) => {
          onChange(next, options);
          set(next);
        }}
      />
    )
  );
}
let unmount;
const show = async (start = {}) => {
  ({ unmount } = render(
    <LedgerSetupProvider>
      <Page start={start} />
    </LedgerSetupProvider>
  ));
  await pass(0);
};
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const writeAndLeave = (label, value) => {
  write(label, value);
  fireEvent.blur(field(label)); // Tarih, alandan çıkınca beklemeden uygulanır.
};
const button = (name) => screen.queryByRole('button', { name });
const options = (label) =>
  within(field(label))
    .getAllByRole('option')
    .map(({ textContent }) => textContent);
const pass = (ms) => act(async () => void jest.advanceTimersByTime(ms));
const last = () => onChange.mock.calls.at(-1)[0];
const as = (me) =>
  ledgerApi.me.mockResolvedValue({
    admin: false,
    hasAccess: true,
    levels: {},
    today: '2026-12-28',
    ...me,
  });

beforeEach(() => {
  jest.useFakeTimers();
  localStorage.setItem('auth_user', 'ayse');
  ['me', 'setup', 'creators'].forEach((name) => jest.spyOn(ledgerApi, name));
  as();
  ledgerApi.setup.mockResolvedValue(SETUP);
  ledgerApi.creators.mockResolvedValue(['ayse', 'Mehmet']);
});
afterEach(() => jest.useRealTimers());

describe('seçimler', () => {
  test.each([
    ['Tür', 'EXPENSE', { type: 'EXPENSE' }],
    ['Başlangıç', '2026-12-01', { from: '2026-12-01' }],
    ['Bitiş', '2026-12-05', { to: '2026-12-05' }],
    ['Kasa', '11', { registerId: 11 }],
    ['Ödeme şekli', 'CARD', { method: 'CARD' }],
    ['Banka', '5', { bankId: 5 }],
    ['Gider türü', '8', { categoryId: 8 }],
    ['Giren kişi', 'Mehmet', { createdBy: 'Mehmet' }],
  ])('%s seçilince ötekiler kalır, boşaltılınca kalkar', async (label, value, expected) => {
    await show({ q: 'masa' });
    writeAndLeave(label, value);
    expect(last()).toEqual({ q: 'masa', ...expected });
    writeAndLeave(label, '');
    expect(last()).toEqual({ q: 'masa' });
  });

  test.each([
    ['İptal edilenleri göster', 'includeCancelled'],
    ['Yalnızca kontrol edilmemişler', 'unchecked'],
  ])('%s açılıp kapanır', async (label, name) => {
    await show();
    fireEvent.click(field(label));
    expect(last()).toEqual({ [name]: true });
    fireEvent.click(field(label));
    expect(last()).toEqual({});
  });

  test('pasif olanlar da süzülebilir ve sondadır', async () => {
    await show();
    expect(options('Banka')).toEqual(['Tüm bankalar', 'Ziraat Bankası', 'Eski Banka (pasif)']);
    expect(options('Kasa')).toEqual(['Tüm kasalar', 'Merkez, Ana Kasa', 'Çarşı, Şube Kasası (pasif)']);
  });

  test('mağaza seçiliyken yalnızca onun kasaları sunulur', async () => {
    await show({ branchId: 2 });
    expect(options('Kasa')).toEqual(['Tüm kasalar', 'Çarşı, Şube Kasası (pasif)']);
  });

  test('devreden alacak türü yalnızca yöneticiye sunulur', async () => {
    await show();
    expect(options('Tür')).not.toContain('Devreden banka alacağı');
  });

  test('yönetici devreden alacak türünü görür', async () => {
    as({ admin: true });
    await show();
    expect(options('Tür')).toContain('Devreden banka alacağı');
  });
});

test('hazır dönem öteki süzgeçlere dokunmaz, yeniden basınca kalkar', async () => {
  await show({ type: 'SALE' });
  write('Bitiş', '2026-12-02');
  fireEvent.click(button('Geçen ay'));
  expect(last()).toEqual({ type: 'SALE', from: '2026-11-01', to: '2026-11-30' });
  await pass(1000); // Yarım kalan tarih seçilen dönemi bozmamalı.
  expect(onChange).toHaveBeenCalledTimes(1);
  expect(button('Geçen ay')).toHaveAttribute('aria-pressed', 'true');
  fireEvent.click(button('Geçen ay'));
  expect(last()).toEqual({ type: 'SALE' });
});

describe('Temizle', () => {
  // Odak yazı alanına geçseydi telefonda klavye açılıp sonuçları kapatırdı.
  test('bütün süzgeçleri kaldırır, odak filtreler bölümünde kalır', async () => {
    await show({ q: 'masa', branchId: 1, type: 'SALE', from: '2026-12-01', includeCancelled: true });
    fireEvent.click(button('Temizle'));
    expect(last()).toEqual({});
    expect(field('Ara')).toHaveValue('');
    expect(screen.getByRole('region', { name: 'Filtreler' })).toHaveFocus();
    expect(field('Tür')).toHaveValue('');
    expect(button('Temizle')).toBeDisabled();
    await pass(1000);
    expect(onChange).toHaveBeenCalledTimes(1);
  });

  test('henüz gönderilmemiş aramayı ve yarım tarihi de kaldırır', async () => {
    await show();
    write('Bitiş', '0002-12-01');
    write('Ara', 'masa');
    fireEvent.click(button('Temizle'));
    await pass(1000);
    expect(field('Ara')).toHaveValue('');
    expect(field('Bitiş')).toHaveValue('');
    expect(onChange.mock.calls.map(([next]) => next)).toEqual([{}]);
  });

  test('uygulanmayı bekleyen tarih sonradan geri gelmez', async () => {
    await show({ type: 'SALE' });
    write('Bitiş', '2026-12-05');
    fireEvent.click(button('Temizle'));
    await pass(1000);
    expect(field('Bitiş')).toHaveValue('');
    expect(onChange.mock.calls.map(([next]) => next)).toEqual([{}]);
  });

  // Süzgeç seçilince satır eklenip liste kaymasın diye hep yerindedir.
  test('süzgeç yokken kapalıdır, yazmaya başlayınca açılır', async () => {
    await show();
    expect(button('Temizle')).toBeDisabled();
    write('Ara', 'm');
    expect(button('Temizle')).toBeEnabled();
  });
});

describe('diğer filtreler düğmesi', () => {
  test('kaç gizli süzgecin etkin olduğunu söyler, görünenleri saymaz', async () => {
    await show({ type: 'SALE', q: 'masa', from: '2026-12-01', method: 'CARD', includeCancelled: true });
    const toggle = button('Diğer filtreler · 2 etkin');
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    const rest = screen.getByTestId('more-filters');
    expect(toggle).toHaveAttribute('aria-controls', rest.id);
    expect(within(rest).getByLabelText('Ödeme şekli')).toBeInTheDocument();
    expect(within(rest).queryByLabelText('Tür')).not.toBeInTheDocument();
    expect(rest).not.toHaveClass('gunluk-more-open');
    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(rest).toHaveClass('gunluk-more-open');
  });

  test('gizli süzgeç yokken sayı yazmaz', async () => {
    await show({ type: 'SALE' });
    expect(button('Diğer filtreler')).toBeInTheDocument();
  });
});

describe('arama', () => {
  test('300 ms bekler, son hâli bir kez ve geçmişe adım eklemeden gönderir', async () => {
    await show({ type: 'SALE' });
    write('Ara', 'ma');
    await pass(299);
    write('Ara', ' masa ');
    await pass(299);
    expect(onChange).not.toHaveBeenCalled();
    await pass(1);
    expect(onChange.mock.calls).toEqual([[{ type: 'SALE', q: 'masa' }, { replace: true }]]);
    expect(field('Ara')).toHaveValue(' masa ');
  });

  test('beklerken değişen başka süzgeci ezmez', async () => {
    await show();
    write('Ara', 'masa');
    await pass(100);
    write('Tür', 'SALE');
    await pass(300);
    expect(last()).toEqual({ type: 'SALE', q: 'masa' });
  });

  test('adres dışarıdan değişince (geri tuşu) kutu da değişir, yeniden gönderilmez', async () => {
    await show({ q: 'masa' });
    await act(async () => setValue({ q: 'koltuk' }));
    expect(field('Ara')).toHaveValue('koltuk');
    await pass(1000);
    expect(onChange).not.toHaveBeenCalled();
  });

  test('sayfadan çıkılınca bekleyen arama gönderilmez', async () => {
    await show();
    write('Ara', 'masa');
    unmount();
    await pass(1000);
    expect(onChange).not.toHaveBeenCalled();
  });
});

describe('giren kişi listesi', () => {
  test('yüklenemezse ötekiler çalışır, yeniden denenir', async () => {
    ledgerApi.creators.mockRejectedValueOnce(new Error('Network Error'));
    await show({ createdBy: 'silinmiş' });
    expect(screen.getByText(/Kişi listesi yüklenemedi/)).toBeInTheDocument();
    expect(field('Giren kişi')).toHaveValue('silinmiş');
    write('Tür', 'SALE');
    expect(last()).toEqual({ createdBy: 'silinmiş', type: 'SALE' });
    await act(async () => void fireEvent.click(button('Yeniden dene')));
    expect(options('Giren kişi')).toEqual(['Herkes', 'ayse', 'Mehmet', 'silinmiş']);
    expect(screen.queryByText(/Kişi listesi yüklenemedi/)).not.toBeInTheDocument();
  });
});
