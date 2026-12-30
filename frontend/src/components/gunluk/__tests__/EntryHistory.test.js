import React from 'react';
import { render, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import EntryHistory from '../EntryHistory';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const show = async (before, after) => {
  jest
    .spyOn(ledgerApi, 'entryHistory')
    .mockResolvedValue([
      { action: 'UPDATE', changedBy: 'ali', changedAt: '2026-12-21T10:00:00', reason: null, before, after },
    ]);
  render(<EntryHistory entryId={70} />);
  const [change] = await screen.findAllByRole('listitem');
  return within(change)
    .getAllByText(/→/)
    .map(({ textContent }) => textContent);
};
const line = (dueDate, amount) => ({ dueDate, amount });

// Satır yalnızca kimin değiştirdiğini söylüyordu; vadenin ne olduğu okunamıyordu.
test('vade değişiminde yalnızca değişen, eklenen ve kaldırılan taksitler yazar', async () => {
  const kept = line('2026-12-10', 100);
  expect(
    await show(
      { instalments: [kept, line('2027-01-10', 100)] },
      { instalments: [kept, line('2027-02-10', 60), line('2027-03-10', 40)] }
    )
  ).toEqual(['2. taksit: 10.01.2027 ₺100,00 → 10.02.2027 ₺60,00', '3. taksit: yok → 10.03.2027 ₺40,00']);
});

test('kaldırılan taksit ve düşürülen peşinat yazar', async () => {
  expect(
    await show(
      { downPayment: 2000, instalments: [line('2027-01-10', 100), line('2027-02-10', 100)] },
      { downPayment: 1500, instalments: [line('2027-01-10', 700)] }
    )
  ).toEqual([
    'Peşinat: ₺2.000,00 → ₺1.500,00',
    '1. taksit: 10.01.2027 ₺100,00 → 10.01.2027 ₺700,00',
    '2. taksit: 10.02.2027 ₺100,00 → yok',
  ]);
});

test('müşteri, telefon, kesinti ve karşı banka değişikliği yazar', async () => {
  expect(
    await show(
      { customerName: 'Ali', customerPhone: null, expectedCommission: 90, counterBankName: 'Ziraat' },
      { customerName: 'Ali Kaya', customerPhone: '0532', expectedCommission: 89.5, counterBankName: 'Akbank' }
    )
  ).toEqual([
    'Paranın geçtiği banka: Ziraat → Akbank',
    'Banka kesintisi: ₺90,00 → ₺89,50',
    'Müşteri: Ali → Ali Kaya',
    'Telefon: boş → 0532',
  ]);
});

test.each([
  ['EXPENSE', 'Bankadan ödenen'],
  ['SALE', 'Havale'],
])('%s kaydında hesaptan ödeme "%s" yazar', async (type, name) => {
  expect(await show({ type, method: 'CASH' }, { type, method: 'TRANSFER' })).toEqual([
    `Ödeme şekli: Nakit → ${name}`,
  ]);
});
