import React from 'react';
import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { MemoryRouter } from 'react-router-dom';
import AdminLayout from '../AdminLayout';

jest.mock('../../components/Navbar', () => () => null);
jest.mock('../../components/AssistantWidget', () => () => <p>Cezeri penceresi</p>);
jest.mock('../../hooks/useAssistantFlags', () => ({
  useAssistantFlags: () => ({ flags: { wmsEnabled: true } }),
}));
jest.mock('../../hooks/useSiteSettings', () => ({ useSiteSettings: () => ({ get: () => '' }) }));
jest.mock('../../hooks/useSessionGuard', () => ({ useSessionGuard: () => ({ warningOpen: false }) }));

const open = (role) => {
  localStorage.setItem('auth_token', 'jeton');
  localStorage.setItem('auth_role', role);
  render(
    <MemoryRouter>
      <AdminLayout />
    </MemoryRouter>
  );
};

afterEach(() => localStorage.clear());

test('Cezeri penceresi Günlük Kullanıcısına açılmaz', () => {
  open('FINANCE');
  expect(screen.queryByText('Cezeri penceresi')).not.toBeInTheDocument();
});

test('Cezeri penceresi stok kullanıcısında durur', () => {
  open('STOCK_IN');
  expect(screen.getByText('Cezeri penceresi')).toBeInTheDocument();
});
