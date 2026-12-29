import React from 'react';
import { render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { RevisionEntry } from '../ReceiptEditHistory';

jest.mock('axios', () => ({ get: jest.fn() }));

const entry = {
  revision: 2,
  editedBy: 'yönetici',
  editedAt: '2026-12-29T10:00:00',
  itemsBefore: [],
  itemsAfter: [],
};

test('fiş no değişikliği geçmişte eski ve yeni değeriyle yazar', () => {
  render(<RevisionEntry entry={{ ...entry, paperSlipBefore: 'A-12', paperSlipAfter: 'B-12' }} />);
  expect(screen.getByText(/Elle fiş no/)).toHaveTextContent('A-12B-12');
});

test('fiş no değişmediyse geçmişte satırı yoktur', () => {
  render(<RevisionEntry entry={{ ...entry, paperSlipBefore: 'A-12', paperSlipAfter: 'A-12' }} />);
  expect(screen.queryByText(/Elle fiş no/)).not.toBeInTheDocument();
});
