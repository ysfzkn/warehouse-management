import React from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import CloseDayModal from '../CloseDayModal';
import ReopenDayModal from '../ReopenDayModal';
import { AdminToastProvider } from '../../AdminToast';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const DATE = '2026-12-27';
const REGISTER = {
  registerId: 11,
  registerName: 'Ana Kasa',
  branchName: 'Merkez',
  balance: 7960,
  closing: null,
  closable: true,
  locked: false,
};
const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();
const show = (Modal, register = REGISTER) =>
  render(
    <AdminToastProvider>
      <Modal register={register} date={DATE} onSaved={onSaved} onClose={onClose} onReload={onReload} />
    </AdminToastProvider>
  );
const counted = () => screen.getByLabelText('Saydığınız nakit (₺)');
const count = (value) => fireEvent.change(counted(), { target: { value } });
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const refused = (errorCode, message) =>
  Object.assign(new Error(message), { response: { status: 409, data: { errorCode, message } } });

beforeEach(() => {
  onReload.mockResolvedValue(undefined);
  jest.spyOn(ledgerApi, 'closeDay').mockResolvedValue({});
  jest.spyOn(ledgerApi, 'reopenDay').mockResolvedValue({});
  jest.spyOn(ledgerApi, 'day').mockResolvedValue({ registers: [REGISTER] });
});

describe('gün sonu', () => {
  test('sayım farkı: 7.000 / 7.960 → "Kasada ₺960,00 eksik."', () => {
    show(CloseDayModal);
    expect(screen.getByRole('dialog', { name: 'Merkez, Ana Kasa, gün sonu' })).toHaveTextContent('₺7.960,00');
    count('7.000');
    expect(screen.getByRole('status')).toHaveTextContent('Kasada ₺960,00 eksik.');
  });

  test.each([
    ['7960', 'Kasa tam.'],
    ['7960,10', 'Kasada ₺0,10 fazla.'],
    ['0', 'Kasada ₺7.960,00 eksik.'],
  ])('%s sayılınca: %s', (text, message) => {
    show(CloseDayModal);
    count(text);
    expect(screen.getByRole('status')).toHaveTextContent(message);
  });

  test('boş ya da okunamayan sayım sıfır sayılmaz, gönderilmez', async () => {
    show(CloseDayModal);
    for (const text of ['', '1.25,50']) {
      count(text);
      expect(screen.getByRole('status')).toHaveTextContent('Saydığınız tutarı yazın.');
      await press('Kasayı kapat');
      expect(counted()).toBeInvalid();
    }
    expect(ledgerApi.closeDay).not.toHaveBeenCalled();
  });

  test('ekranda görülen tutar ve günle gönderilir', async () => {
    show(CloseDayModal);
    count('7.000');
    await press('Kasayı kapat');
    expect(ledgerApi.closeDay).toHaveBeenCalledWith({
      registerId: 11,
      date: DATE,
      counted: 7000,
      expected: 7960,
    });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('sayarken satış geldiyse sayılan korunur, yeni fark gösterilir ve yeniden onay beklenir', async () => {
    show(CloseDayModal);
    count('7960');
    ledgerApi.closeDay.mockRejectedValueOnce(refused('LEDGER_004', 'Değişti.'));
    ledgerApi.day.mockResolvedValue({ registers: [{ ...REGISTER, balance: 8160 }] });
    await press('Kasayı kapat');
    expect(ledgerApi.day).toHaveBeenCalledWith({ date: DATE });
    expect(onReload).toHaveBeenCalled();
    expect(counted()).toHaveValue('7960');
    expect(screen.getByRole('status')).toHaveTextContent('Kasada ₺200,00 eksik.');
    expect(screen.getByRole('alert')).toHaveTextContent('Olması gereken tutar yenilendi');
    expect(ledgerApi.closeDay).toHaveBeenCalledTimes(1);
    await press('Kasayı kapat');
    expect(ledgerApi.closeDay).toHaveBeenLastCalledWith(expect.objectContaining({ expected: 8160 }));
  });

  test('bu arada başkası kapattıysa pencere sebebi söyleyerek kapanır', async () => {
    show(CloseDayModal);
    count('7960');
    ledgerApi.closeDay.mockRejectedValueOnce(refused('LEDGER_004', 'Değişti.'));
    ledgerApi.day.mockResolvedValue({ registers: [{ ...REGISTER, closable: false, locked: true }] });
    await press('Kasayı kapat');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(
      screen.getByText('Bu gün artık kapatılamıyor. Kasanın güncel durumuna bakın.')
    ).toBeInTheDocument();
  });

  test('yeni tutar okunamazsa sunucunun sebebi ve sayılan kalır', async () => {
    show(CloseDayModal);
    count('7960');
    ledgerApi.closeDay.mockRejectedValueOnce(refused('LEDGER_004', 'Tutar değişti.'));
    ledgerApi.day.mockRejectedValue(new Error('Network Error'));
    await press('Kasayı kapat');
    expect(screen.getByRole('alert')).toHaveTextContent('Tutar değişti.');
    expect(counted()).toHaveValue('7960');
  });

  test('yanıt gelmezse kasanın durumuna bakması söylenir', async () => {
    show(CloseDayModal);
    count('7960');
    ledgerApi.closeDay.mockRejectedValueOnce(new Error('Network Error'));
    await press('Kasayı kapat');
    expect(screen.getByRole('alert')).toHaveTextContent('kapatılmış olabilir');
    expect(onReload).toHaveBeenCalled();
  });
});

describe('günü açma', () => {
  const closed = { ...REGISTER, closing: { id: 70, date: DATE, reopenable: true } };

  test('etkisini söyler ve sebepsiz açmaz', async () => {
    show(ReopenDayModal, closed);
    expect(screen.getByRole('dialog', { name: 'Merkez, Ana Kasa, günü aç' })).toHaveTextContent(
      'Kapanışla yazılan kasa farkı kalkar ve bu kapanışın kilitlediği günlere yeniden kayıt girilebilir.'
    );
    await press('Günü aç');
    expect(ledgerApi.reopenDay).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('Açma sebebi'), { target: { value: ' Unutulan satış ' } });
    await press('Günü aç');
    expect(ledgerApi.reopenDay).toHaveBeenCalledWith(70, { reason: 'Unutulan satış' });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('ret sebebi pencerede görünür ve arkadaki gün yenilenir', async () => {
    show(ReopenDayModal, closed);
    fireEvent.change(screen.getByLabelText('Açma sebebi'), { target: { value: 'x' } });
    ledgerApi.reopenDay.mockRejectedValueOnce(refused('LEDGER_002', '29.12.2026 gününde kasa eksiye düşer.'));
    await press('Günü aç');
    expect(screen.getByRole('alert')).toHaveTextContent('29.12.2026 gününde kasa eksiye düşer.');
    expect(onReload).toHaveBeenCalledTimes(1);
    expect(onSaved).not.toHaveBeenCalled();
  });
});
