import React from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { AdminToastProvider } from '../../components/AdminToast';
import { ledgerApi } from '../../utils/ledgerApi';
import { LedgerSetupProvider, useLedgerSetup } from '../useLedgerSetup';
import { useLedgerWindow } from '../useLedgerWindow';
import { useNewEntryWindow } from '../useNewEntryWindow';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const reload = jest.fn();
const saved = {};
const closed = {};
const Fake = ({ name, onSaved, onClose }) => {
  saved[name] = onSaved;
  closed[name] = onClose;
  return <p role="dialog">{name}</p>;
};

describe('pencere yalnızca kendini kapatır', () => {
  const Page = () => {
    const { show, element } = useLedgerWindow(reload);
    return (
      <>
        {['ilk', 'ikinci'].map((name) => (
          <button key={name} type="button" onClick={() => show(Fake, { name })}>
            {name}
          </button>
        ))}
        {element}
      </>
    );
  };
  const open = (name) => fireEvent.click(screen.getByRole('button', { name }));

  // Yerine başkası açılmış pencerenin geç gelen başarısı, yeni pencerede yazılanları silmesin.
  test('eski pencerenin geç sonucu yenisini kapatmaz, sayfa yine yenilenir', () => {
    render(<Page />);
    open('ilk');
    open('ikinci');
    act(() => saved.ilk());
    act(() => closed.ilk());
    expect(screen.getByRole('dialog')).toHaveTextContent('ikinci');
    expect(reload).toHaveBeenCalledTimes(1);
    act(() => closed.ikinci());
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });
});

describe('geç gelen gün yanıtı', () => {
  const ME = { admin: true, hasAccess: true, levels: {}, today: '2026-12-28' };
  const register = (id) => ({ id, name: 'Ana Kasa', openingDate: '2026-12-01', active: true });
  const branch = (id) => ({ id, name: `Mağaza ${id}`, active: true, registers: [register(id * 10)] });
  const Opener = ({ pickedDate, branchId }) => {
    const { show, isOpen, element } = useLedgerWindow(reload);
    const { openNew } = useNewEntryWindow({ pickedDate, branchId, show, isOpen });
    return (
      <>
        <button type="button" onClick={() => openNew('SALE')}>
          Satış
        </button>
        <button type="button" onClick={() => show(Fake, { name: 'başka' })}>
          Başka
        </button>
        {element}
      </>
    );
  };
  const Page = (props) => useLedgerSetup().setup && <Opener {...props} />;
  const page = (content) => (
    <AdminToastProvider>
      <LedgerSetupProvider>{content}</LedgerSetupProvider>
    </AdminToastProvider>
  );
  const start = async () => {
    jest.spyOn(ledgerApi, 'me').mockResolvedValue(ME);
    jest
      .spyOn(ledgerApi, 'setup')
      .mockResolvedValue({ branches: [branch(1), branch(2)], banks: [], categories: [] });
    const { rerender } = render(page(<Page pickedDate={null} branchId={1} />));
    await screen.findByRole('button', { name: 'Satış' });
    let answer;
    ledgerApi.me.mockReturnValue(
      new Promise((resolve) => {
        answer = resolve;
      })
    );
    fireEvent.click(screen.getByRole('button', { name: 'Satış' }));
    return { rerender, answer: () => act(async () => answer(ME)) };
  };

  test('hiçbir şey değişmediyse pencereyi açar', async () => {
    const { answer } = await start();
    await answer();
    expect(screen.getByRole('dialog', { name: 'Satış ekle' })).toBeInTheDocument();
  });

  test('açık pencerenin yerine geçmez', async () => {
    const { answer } = await start();
    fireEvent.click(screen.getByRole('button', { name: 'Başka' }));
    await answer();
    expect(screen.getByRole('dialog')).toHaveTextContent('başka');
  });

  test.each([
    ['gün', <Page pickedDate="2026-12-27" branchId={1} />],
    ['mağaza', <Page pickedDate={null} branchId={2} />],
    ['sayfa', <p>Giderler</p>],
  ])('%s değiştiyse düşer', async (_, content) => {
    const { rerender, answer } = await start();
    rerender(page(content));
    await answer();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });
});
