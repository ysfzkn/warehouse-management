import React from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import GrantTable from '../GrantTable';
import { AdminToastProvider } from '../../AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const BRANCHES = [
  { id: 1, name: 'Merkez', active: true },
  { id: 2, name: 'Çarşı', active: false },
];
const AYSE = { userId: 10, username: 'ayse', levels: { 1: 'RECORD' } };
const MEHMET = { userId: 11, username: 'mehmet', levels: {} };

/** Başka sayfaya geçer; bildirimler yönetim çerçevesinde kalır. */
let leave;
const show = async () => {
  const page = (table) => (
    <AdminToastProvider>
      <MemoryRouter>{table}</MemoryRouter>
    </AdminToastProvider>
  );
  const { rerender } = render(page(<GrantTable branches={BRANCHES} />));
  leave = () => rerender(page(null));
  await waitFor(() => expect(screen.queryByText('Yükleniyor…')).not.toBeInTheDocument());
};
const cell = (name) => screen.getByLabelText(name);
const choose = (name, level) => fireEvent.change(cell(name), { target: { value: level } });
const refused = (message) =>
  Object.assign(new Error(message), {
    response: { status: 400, data: { errorCode: 'VALIDATION_002', message } },
  });
/** Yanıtları testin verdiği saveGrant çağrıları, geliş sırasıyla. */
const holdAnswers = () => {
  const calls = [];
  ledgerApi.saveGrant.mockImplementation(
    (body) => new Promise((resolve, reject) => calls.push({ body, resolve, reject }))
  );
  return calls;
};
const answer = (call, levels) =>
  act(async () => call.resolve({ userId: call.body.userId, username: '', levels }));

beforeEach(() => {
  jest.spyOn(ledgerApi, 'grants').mockResolvedValue([AYSE, MEHMET]);
  jest.spyOn(ledgerApi, 'saveGrant').mockImplementation(async ({ userId, branchId, level }) => ({
    userId,
    username: '',
    levels: level ? { [branchId]: level } : {},
  }));
});

test('her kişinin her mağazadaki seviyesi kendi etiketiyle görünür', async () => {
  await show();
  expect(cell('ayse, Merkez')).toHaveValue('RECORD');
  expect(cell('ayse, Çarşı (pasif)')).toHaveValue('');
  expect(
    within(cell('mehmet, Merkez'))
      .getAllByRole('option')
      .map((o) => o.textContent)
  ).toEqual(['Erişim yok', 'Görür', 'Kayıt girer', 'Yönetir']);
});

test('"Erişim yok" seçilince yetki null gönderilir', async () => {
  await show();
  choose('ayse, Merkez', '');
  expect(ledgerApi.saveGrant).toHaveBeenCalledWith({ userId: 10, branchId: 1, level: null });
  await waitFor(() => expect(cell('ayse, Merkez')).toHaveAttribute('aria-busy', 'false'));
  expect(cell('ayse, Merkez')).toHaveValue('');
});

test('istek hata verirse seçim eski değerine döner ve sebep o hücrede görünür', async () => {
  await show();
  ledgerApi.saveGrant.mockRejectedValue(refused('Yönetici her mağazada yetkilidir.'));
  choose('ayse, Merkez', '');
  expect(await screen.findByRole('alert')).toHaveTextContent('Yönetici her mağazada yetkilidir.');
  expect(cell('ayse, Merkez')).toHaveValue('RECORD');
  expect(cell('ayse, Merkez')).toHaveAccessibleDescription('Yönetici her mağazada yetkilidir.');
  expect(cell('mehmet, Merkez')).toBeValid();
});

test('bir hücre kaydedilirken öbürleri kilitlenmez ve geri dönmez', async () => {
  await show();
  const calls = holdAnswers();
  choose('ayse, Merkez', 'MANAGE');
  choose('ayse, Çarşı (pasif)', 'VIEW');
  expect(calls.map((c) => c.body.branchId)).toEqual([1, 2]);
  // Çarşı'nın yanıtı Merkez'i henüz eski hâliyle taşır.
  await answer(calls[1], { 1: 'RECORD', 2: 'VIEW' });
  expect(cell('ayse, Merkez')).toHaveValue('MANAGE');
  await act(async () => calls[0].reject(refused('Olmadı.')));
  expect(cell('ayse, Merkez')).toHaveValue('RECORD');
  expect(cell('ayse, Çarşı (pasif)')).toHaveValue('VIEW');
});

test('bir hücrenin geç yanıtı, bu arada kaydedilmiş öbür hücreyi eski hâline döndürmez', async () => {
  await show();
  const calls = holdAnswers();
  choose('ayse, Merkez', 'MANAGE');
  choose('ayse, Çarşı (pasif)', 'VIEW');
  await answer(calls[0], { 1: 'MANAGE' });
  await answer(calls[1], { 1: 'RECORD', 2: 'VIEW' });
  expect(cell('ayse, Merkez')).toHaveValue('MANAGE');
  expect(cell('ayse, Çarşı (pasif)')).toHaveValue('VIEW');
});

test('aynı hücrede son seçim kazanır: istekler sırayla gider, aradaki seçim atlanır', async () => {
  await show();
  const calls = holdAnswers();
  choose('ayse, Merkez', 'VIEW');
  choose('ayse, Merkez', '');
  choose('ayse, Merkez', 'MANAGE');
  expect(calls).toHaveLength(1);
  await answer(calls[0], { 1: 'VIEW' });
  expect(cell('ayse, Merkez')).toHaveValue('MANAGE');
  expect(calls.map((c) => c.body.level)).toEqual(['VIEW', 'MANAGE']);
  // İkincisi reddedilirse sunucunun onayladığı son değere dönülür.
  await act(async () => calls[1].reject(refused('Olmadı.')));
  expect(cell('ayse, Merkez')).toHaveValue('VIEW');
});

test('eski isteğin hatası yeni seçimi bozmaz', async () => {
  await show();
  const calls = holdAnswers();
  choose('ayse, Merkez', 'VIEW');
  choose('ayse, Merkez', 'MANAGE');
  await act(async () => calls[0].reject(refused('Olmadı.')));
  expect(cell('ayse, Merkez')).toHaveValue('MANAGE');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  await answer(calls[1], { 1: 'MANAGE' });
  expect(cell('ayse, Merkez')).toHaveValue('MANAGE');
});

describe('yanıt gelmediyse kaydedilip kaydedilmediği sunucudan öğrenilir', () => {
  const loseAnswer = async (levelsOnServer) => {
    await show();
    ledgerApi.saveGrant.mockRejectedValue(new Error('Network Error'));
    ledgerApi.grants.mockResolvedValue([{ ...AYSE, levels: levelsOnServer }, MEHMET]);
    choose('ayse, Merkez', '');
    await waitFor(() => expect(cell('ayse, Merkez')).toHaveAttribute('aria-busy', 'false'));
  };

  test('kaydedilmişse seçim kalır, hata gösterilmez', async () => {
    await loseAnswer({});
    expect(cell('ayse, Merkez')).toHaveValue('');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  test('kaydedilmemişse eski yetki ve sebep görünür', async () => {
    await loseAnswer({ 1: 'RECORD' });
    expect(cell('ayse, Merkez')).toHaveValue('RECORD');
    expect(screen.getByRole('alert')).toHaveTextContent('Sunucuya ulaşılamadı');
  });
});

// Aksi hâlde yönetici, kalkmayan bir erişimi kalktı sanır.
test('sayfadan çıkıldıktan sonra reddedilen kayıt kişi ve mağaza adıyla bildirilir', async () => {
  await show();
  const calls = holdAnswers();
  choose('ayse, Merkez', '');
  leave();
  await act(async () => calls[0].reject(refused('Olmadı.')));
  expect(screen.getByText('ayse, Merkez: yetki kaydedilemedi. Olmadı.')).toBeInTheDocument();
});

test('sayfadayken reddedilen kayıt ayrıca bildirim olarak çıkmaz', async () => {
  await show();
  const calls = holdAnswers();
  choose('ayse, Merkez', '');
  await act(async () => calls[0].reject(refused('Olmadı.')));
  expect(screen.queryByText(/yetki kaydedilemedi/)).not.toBeInTheDocument();
});

test('liste alınamazsa sebep görünür ve yeniden denenir', async () => {
  ledgerApi.grants.mockRejectedValueOnce(refused('Liste okunamadı.'));
  await show();
  expect(screen.getByRole('alert')).toHaveTextContent('Liste okunamadı.');
  fireEvent.click(screen.getByRole('button', { name: /Tekrar Dene/ }));
  await waitFor(() => expect(cell('ayse, Merkez')).toBeInTheDocument());
});

test('yetki verilecek kişi yoksa nereden ekleneceği söylenir', async () => {
  ledgerApi.grants.mockResolvedValue([]);
  await show();
  expect(screen.queryByRole('table')).not.toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Ayarlar' })).toHaveAttribute('href', '/admin-settings');
});
