import React, { useState } from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import DateRange from '../DateRange';

const onRange = jest.fn();
function Page({ start, ...props }) {
  const [range, setRange] = useState(start);
  return (
    <DateRange
      range={range}
      max="2026-12-28"
      onRange={(next) => {
        onRange(next);
        setRange(next);
      }}
      {...props}
    />
  );
}
const show = (props) => render(<Page start={{ from: '2026-12-01', to: '2026-12-28' }} {...props} />);
const from = () => screen.getByLabelText('Başlangıç');
const to = () => screen.getByLabelText('Bitiş');
const write = (field, value) => fireEvent.change(field, { target: { value } });
const pass = (ms) => act(() => void jest.advanceTimersByTime(ms));

beforeEach(() => jest.useFakeTimers());
afterEach(() => jest.useRealTimers());

// Tarih alanı yıl yazılırken 0002, 0020, 0202 yıllarını bildirir.
test('yıl yazılırken aralık değişmez, tarih tamamlanınca bir kez değişir', () => {
  show();
  ['0002-12-15', '0020-12-15', '0202-12-15'].forEach((value) => {
    write(to(), value);
    expect(to()).toHaveValue(value);
    pass(1000);
  });
  expect(onRange).not.toHaveBeenCalled();
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  write(to(), '2026-12-15');
  pass(1000);
  expect(onRange.mock.calls).toEqual([[{ from: '2026-12-01', to: '2026-12-15' }]]);
});

test('yarım bırakılan yıl alandan çıkınca söylenir', () => {
  show();
  write(to(), '0026-12-15');
  fireEvent.blur(to());
  expect(to()).toBeInvalid();
  expect(to()).toHaveAccessibleDescription('Yılı dört haneyle yazın, örneğin 2026.');
});

test('ters aralık bir kez, sesli okunacak biçimde ve iki alana bağlı söylenir', () => {
  show();
  write(to(), '2026-11-01');
  fireEvent.blur(to());
  const reason = 'Başlangıç, bitişten sonra olamaz. Tarihlerden birini düzeltin.';
  expect(screen.getByRole('alert')).toHaveTextContent(reason);
  [from(), to()].forEach((field) => {
    expect(field).toBeInvalid();
    expect(field).toHaveAccessibleDescription(reason);
  });
  write(from(), '2026-10-01');
  fireEvent.blur(from());
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  expect(from()).toBeValid();
});

test('boş uç süzgeci kaldırır', () => {
  show();
  write(from(), '');
  fireEvent.blur(from());
  expect(onRange).toHaveBeenLastCalledWith({ from: '', to: '2026-12-28' });
});

// "15" yazılırken önce ayın 1'i bildirilir; o ara değer ne istenir ne de ters aralık sayılır.
test('gün yazılırken ara tarihler bildirilmez, yazmaya ara verilince son hâli bir kez bildirilir', () => {
  show({ start: { from: '2026-12-10', to: '2026-12-28' } });
  write(to(), '2026-12-01');
  pass(400);
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  write(to(), '2026-12-15');
  expect(to()).toHaveValue('2026-12-15');
  pass(1000);
  expect(onRange.mock.calls).toEqual([[{ from: '2026-12-10', to: '2026-12-15' }]]);
});

test('alandan çıkınca beklenmeden bir kez bildirilir', () => {
  show();
  write(to(), '2026-12-15');
  fireEvent.blur(to(), { relatedTarget: from() });
  expect(onRange).toHaveBeenCalledTimes(1);
  pass(1000);
  expect(onRange).toHaveBeenCalledTimes(1);
});

// Hemen bildirilseydi araya giren uyarı düğmeyi kaydırır, tıklama boşa giderdi.
test('düğmeye geçerken bildirim bekleme süresinin sonuna kalır', () => {
  show();
  const button = document.body.appendChild(document.createElement('button'));
  write(to(), '2026-11-15');
  fireEvent.blur(to(), { relatedTarget: button });
  expect(onRange).not.toHaveBeenCalled();
  pass(1000);
  expect(onRange).toHaveBeenCalledTimes(1);
  button.remove();
});

test('zorunlu tarih boşaltılırsa alandan çıkınca geçerli tarih geri gelir', () => {
  show({ required: true });
  write(from(), '');
  pass(1000);
  expect(from()).toHaveValue('');
  fireEvent.blur(from());
  expect(from()).toHaveValue('2026-12-01');
  expect(onRange).not.toHaveBeenCalled();
});
