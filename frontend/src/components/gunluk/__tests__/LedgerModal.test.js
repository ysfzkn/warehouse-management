import React, { useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import LedgerModal from '../LedgerModal';
import LedgerField from '../LedgerField';

const onClose = jest.fn();
const onSubmit = jest.fn();
const windowOf = (props = {}) => (
  <LedgerModal title="Banka ekle" onClose={onClose} onSubmit={onSubmit} {...props}>
    <label>
      Ad
      <input />
    </label>
    <button type="button">Pasife al</button>
  </LedgerModal>
);
const click = (element) => {
  element.focus();
  fireEvent.click(element);
};
const write = (value) => fireEvent.input(nameField(), { target: { value } });
const button = (name) => screen.getByRole('button', { name });
const nameField = () => screen.getByLabelText('Ad');

test('başlığıyla tanınan, .gunluk biçimlerini alan bir penceredir ve ilk alana odaklanır', () => {
  render(windowOf());
  expect(screen.getByRole('dialog', { name: 'Banka ekle' })).toHaveAttribute('aria-modal', 'true');
  expect(screen.getByRole('dialog').matches('.gunluk *')).toBe(true);
  expect(nameField()).toHaveFocus();
});

test('Tab ve Shift+Tab pencerenin uçlarında başa ve sona sarar', () => {
  render(windowOf());
  button('Kaydet').focus();
  // Tarayıcının kendi geçişi engellenmezse odak arkadaki sayfaya kaçar.
  expect(fireEvent.keyDown(button('Kaydet'), { key: 'Tab' })).toBe(false);
  expect(nameField()).toHaveFocus();
  expect(fireEvent.keyDown(nameField(), { key: 'Tab', shiftKey: true })).toBe(false);
  expect(button('Kaydet')).toHaveFocus();
  // Arada tarayıcının sırası geçerlidir.
  button('Pasife al').focus();
  expect(fireEvent.keyDown(button('Pasife al'), { key: 'Tab' })).toBe(true);
});

describe('odak pencereden çıkmışsa', () => {
  const withPage = (modal) => (
    <>
      <button>Arkadaki düğme</button>
      {modal}
    </>
  );

  test('arka plana basmak alandaki odağı bozmaz', () => {
    render(windowOf());
    expect(fireEvent.mouseDown(screen.getByRole('presentation'))).toBe(false);
    // Pencerenin içindeki basışlar (imleç, metin seçme) engellenmez.
    expect(fireEvent.mouseDown(nameField())).toBe(true);
  });

  test('odak sayfadayken Esc kapatır, Tab pencereye döndürür', () => {
    render(windowOf());
    nameField().blur();
    expect(document.body).toHaveFocus();
    expect(fireEvent.keyDown(document.body, { key: 'Tab' })).toBe(false);
    expect(nameField()).toHaveFocus();
    nameField().blur();
    fireEvent.keyDown(document.body, { key: 'Tab', shiftKey: true });
    expect(button('Kaydet')).toHaveFocus();
    button('Kaydet').blur();
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  test('arkadaki düğme odağı alamaz', () => {
    render(withPage(windowOf()));
    button('Arkadaki düğme').focus();
    expect(screen.getByRole('dialog')).toHaveFocus();
  });

  test('üst üste iki pencerede yalnızca üstteki tepki verir', () => {
    const closeTop = jest.fn();
    const both = (topOpen) => (
      <>
        {windowOf()}
        {topOpen && <LedgerModal title="Üstteki" onClose={closeTop} />}
      </>
    );
    const { rerender } = render(both(false));
    rerender(both(true));
    const top = screen.getByRole('dialog', { name: 'Üstteki' });
    expect(top).toHaveFocus();
    fireEvent.keyDown(top, { key: 'Escape' });
    expect(closeTop).toHaveBeenCalledTimes(1);
    expect(onClose).not.toHaveBeenCalled();
    rerender(both(false));
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  // Oturum uyarısı pencerenin üstünde açılır; Esc altındaki yazıyı silmemeli.
  test('Günlük dışı bir pencere açıkken tepki vermez', () => {
    render(
      <>
        {windowOf()}
        <div role="dialog" aria-modal="true" aria-label="Oturum">
          <button>Devam et</button>
        </div>
      </>
    );
    button('Devam et').focus();
    expect(button('Devam et')).toHaveFocus();
    fireEvent.keyDown(button('Devam et'), { key: 'Escape' });
    expect(onClose).not.toHaveBeenCalled();
  });
});

test('Esc ve Vazgeç kapatır, arka plana tıklamak kapatmaz', () => {
  render(windowOf());
  fireEvent.click(screen.getByRole('presentation'));
  expect(onClose).not.toHaveBeenCalled();
  fireEvent.keyDown(nameField(), { key: 'Escape' });
  expect(onClose).toHaveBeenCalledTimes(1);
  fireEvent.click(button('Vazgeç'));
  expect(onClose).toHaveBeenCalledTimes(2);
});

test('kapanınca odak pencereyi açan düğmeye döner', () => {
  const Page = () => {
    const [open, setOpen] = useState(false);
    return (
      <>
        <button onClick={() => setOpen(true)}>Aç</button>
        {open && windowOf({ onClose: () => setOpen(false) })}
      </>
    );
  };
  render(<Page />);
  click(button('Aç'));
  expect(nameField()).toHaveFocus();
  click(button('Vazgeç'));
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(button('Aç')).toHaveFocus();
});

test('kaydederken alanlar ve düğmeler kilitlidir, Esc kapatmaz, sonra odak yerine döner', () => {
  const { rerender } = render(windowOf());
  click(button('Kaydet'));
  expect(onSubmit).toHaveBeenCalledTimes(1);
  rerender(windowOf({ busy: true }));
  expect(button('Kaydediliyor…')).toBeDisabled();
  expect(button('Vazgeç')).toBeDisabled();
  expect(nameField()).toBeDisabled();
  expect(screen.getByRole('dialog')).toHaveFocus();
  fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
  fireEvent.submit(nameField().form);
  expect(onClose).not.toHaveBeenCalled();
  expect(onSubmit).toHaveBeenCalledTimes(1);

  rerender(windowOf({ error: 'Bu ad zaten kullanılıyor.' }));
  expect(screen.getByRole('alert')).toHaveTextContent('Bu ad zaten kullanılıyor.');
  expect(button('Kaydet')).toHaveFocus();
});

test('odaktaki düğme kalkarsa odak sayfaya düşmez', () => {
  const Page = () => {
    const [asking, setAsking] = useState(false);
    return (
      <LedgerModal title={asking ? 'Pasife al' : 'Düzelt'} onClose={onClose} onSubmit={onSubmit}>
        {asking ? <p>Seçilemez olur.</p> : <button onClick={() => setAsking(true)}>Sor</button>}
      </LedgerModal>
    );
  };
  render(<Page />);
  click(button('Sor'));
  expect(screen.getByRole('dialog', { name: 'Pasife al' })).toHaveFocus();
});

test('kaydedilecek bir şey yoksa yalnızca Kapat düğmesi vardır', () => {
  render(windowOf({ onSubmit: undefined }));
  expect(button('Kapat')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
});

test('yazılmış değer varken sekme kapatılırsa tarayıcı uyarır', () => {
  const leave = () => {
    const event = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(event);
    return event.defaultPrevented;
  };
  const { unmount } = render(windowOf());
  expect(leave()).toBe(false);
  write('Z');
  expect(leave()).toBe(true);
  unmount();
  expect(leave()).toBe(false);
});

describe('LedgerField', () => {
  const Form = () => {
    const [name, setName] = useState('');
    const [tried, setTried] = useState(false);
    return (
      <LedgerModal title="Banka ekle" onClose={onClose} onSubmit={() => setTried(true)}>
        <LedgerField label="Not" value="" onChange={() => {}} />
        <LedgerField
          label="Ad"
          hint="Kısa yazın."
          value={name}
          onChange={setName}
          problem={name.length < 3 ? 'En az üç harf yazın.' : ''}
          showProblem={tried}
        />
      </LedgerModal>
    );
  };

  test('hata alandan çıkınca görünür ve alana bağlıdır, düzelince kalkar', () => {
    render(<Form />);
    expect(nameField()).toHaveAccessibleDescription('Kısa yazın.');
    write('Zi');
    expect(screen.queryByText('En az üç harf yazın.')).not.toBeInTheDocument();
    fireEvent.blur(nameField());
    expect(nameField()).toBeInvalid();
    expect(nameField()).toHaveAccessibleDescription('Kısa yazın. En az üç harf yazın.');
    write('Zir');
    expect(nameField()).toBeValid();
  });

  test('boş alandan geçip gitmek hata saymaz; kaydetmek hatalı ilk alana götürür', () => {
    render(<Form />);
    fireEvent.blur(nameField());
    expect(nameField()).toBeValid();
    click(button('Kaydet'));
    expect(nameField()).toBeInvalid();
    expect(nameField()).toHaveFocus();
  });
});
