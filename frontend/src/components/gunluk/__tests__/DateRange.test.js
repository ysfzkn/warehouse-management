import React, { useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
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

// Tarih alanı yıl yazılırken 0002, 0020, 0202 yıllarını bildirir.
test('yıl yazılırken aralık değişmez, tarih tamamlanınca bir kez değişir', () => {
  show();
  ['0002-12-15', '0020-12-15', '0202-12-15'].forEach((value) => {
    write(to(), value);
    expect(to()).toHaveValue(value);
  });
  expect(onRange).not.toHaveBeenCalled();
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  write(to(), '2026-12-15');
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
  const reason = 'Başlangıç, bitişten sonra olamaz. Tarihlerden birini düzeltin.';
  expect(screen.getByRole('alert')).toHaveTextContent(reason);
  [from(), to()].forEach((field) => {
    expect(field).toBeInvalid();
    expect(field).toHaveAccessibleDescription(reason);
  });
  write(from(), '2026-10-01');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  expect(from()).toBeValid();
});

test('boş uç süzgeci kaldırır', () => {
  show();
  write(from(), '');
  expect(onRange).toHaveBeenLastCalledWith({ from: '', to: '2026-12-28' });
});
