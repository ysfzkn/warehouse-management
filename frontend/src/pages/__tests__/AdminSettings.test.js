import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import axios from 'axios';
import AdminSettings from '../AdminSettings';

jest.mock('axios', () => ({ __esModule: true, default: { get: jest.fn() } }));

const USERS = ['users'];

test('Günlük Kullanıcısı rolü seçilir, açıklanır ve listede adıyla görünür', async () => {
  axios.get.mockImplementation(async (url) => ({
    data: url === '/api/users' ? [{ id: 1, username: 'zeynep', role: 'FINANCE' }] : [],
  }));
  render(
    <MemoryRouter>
      <AdminSettings allowedTabs={USERS} />
    </MemoryRouter>
  );
  expect(await screen.findByText('Günlük Kullanıcısı')).toBeInTheDocument();

  fireEvent.click(screen.getByRole('button', { name: 'Yeni Kullanıcı' }));
  fireEvent.change(screen.getByRole('combobox'), { target: { value: 'FINANCE' } });
  expect(screen.getByRole('combobox')).toHaveDisplayValue('Günlük Kullanıcısı');
  expect(
    screen.getByText(
      /Yalnızca Günlük ekranlarını görür\. Mağaza yetkisini Günlük → Mağazalar ve yetkiler ekranından verin\./
    )
  ).toBeInTheDocument();
});
