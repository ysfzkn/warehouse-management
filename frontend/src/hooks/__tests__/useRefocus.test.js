import React, { useState } from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import { useRefocus } from '../useRefocus';

function Page() {
  const [saved, setSaved] = useState(false);
  const refocus = useRefocus(() => screen.getByRole('heading'));
  const reload = async () => {
    setSaved(true);
    refocus();
  };
  return (
    <>
      <h1 tabIndex={-1}>Liste</h1>
      {!saved && <button onClick={reload}>Kaldırılan</button>}
      <button disabled={saved} onClick={reload}>
        Kapanan
      </button>
      <button onClick={reload}>Kalan</button>
    </>
  );
}

test.each([['Kaldırılan'], ['Kapanan']])('%s düğmedeki odak başlığa taşınır', async (name) => {
  render(<Page />);
  const button = screen.getByRole('button', { name });
  button.focus();
  await act(async () => void fireEvent.click(button));
  expect(screen.getByRole('heading')).toHaveFocus();
});

test('yerinde duran odağa dokunmaz', async () => {
  render(<Page />);
  const button = screen.getByRole('button', { name: 'Kalan' });
  button.focus();
  await act(async () => void fireEvent.click(button));
  expect(button).toHaveFocus();
});
