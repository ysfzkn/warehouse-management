import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import axios from 'axios';
import React from 'react';
import { MemoryRouter } from 'react-router-dom';
import { ToastProvider } from '../../components/store/Toast';
import { UNAVAILABLE } from '../../utils/loginError';
import Login from '../Login';
import StoreLoginPage from '../store/StoreLoginPage';

jest.mock('axios', () => ({ __esModule: true, default: { post: jest.fn(), get: jest.fn() } }));

const failed = (status, data) => Object.assign(new Error(String(status)), { response: { status, data } });

beforeEach(() => {
  jest.clearAllMocks();
  localStorage.clear();
});

const SCREENS = [
  ['panel', Login, 'auth_token', 'Kullanıcı adı veya şifre hatalı'],
  ['mağaza', StoreLoginPage, 'customer_token', 'Giriş başarısız. Lütfen bilgilerinizi kontrol edin.'],
];

describe.each(SCREENS)('%s girişi', (_, Page, tokenKey, wrong) => {
  const submit = () => {
    render(
      <MemoryRouter>
        <ToastProvider>
          <Page />
        </ToastProvider>
      </MemoryRouter>
    );
    fireEvent.submit(screen.getByRole('button', { name: /^giriş yap/i }));
  };

  test.each([
    ['503', failed(503, '<html></html>')],
    ['502', failed(502, { message: 'Bad Gateway' })],
    ['bağlantı yok', new Error('Network Error')],
  ])('sunucuya ulaşılamayınca şifre yanlış denmez (%s)', async (_name, error) => {
    axios.post.mockRejectedValue(error);
    submit();
    expect(await screen.findByText(UNAVAILABLE)).toBeTruthy();
    expect(screen.queryByText(wrong)).toBeNull();
  });

  test('bilgiler gerçekten yanlışsa öyle söylenir', async () => {
    axios.post.mockRejectedValue(failed(401, 'Invalid credentials'));
    submit();
    expect(await screen.findByText(wrong)).toBeTruthy();
  });

  test('kilitlenen hesapta sunucunun söylediği yazar', async () => {
    axios.post.mockRejectedValue(failed(429, { message: 'Çok fazla yanlış deneme.' }));
    submit();
    expect(await screen.findByText('Çok fazla yanlış deneme.')).toBeTruthy();
  });

  test('belirteç yerine sayfa dönerse giriş yapılmış sayılmaz', async () => {
    axios.post.mockResolvedValue({ data: '<!doctype html>' });
    submit();
    expect(await screen.findByText(UNAVAILABLE)).toBeTruthy();
    expect(localStorage.getItem(tokenKey)).toBeNull();
  });

  test('doğru bilgiyle belirteç saklanır', async () => {
    axios.post.mockResolvedValue({ data: { token: 't1', username: 'a' } });
    submit();
    await waitFor(() => expect(localStorage.getItem(tokenKey)).toBe('t1'));
  });
});
