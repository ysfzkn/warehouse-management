import { renderHook } from '@testing-library/react';
import { useRequestId } from '../useRequestId';

const UUID = /^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/;

test('kimlik pencere açık kaldıkça aynıdır, yeni pencerede yenidir', () => {
  const { result, rerender } = renderHook(() => useRequestId());
  const id = result.current;
  rerender();
  expect(result.current).toBe(id);
  expect(id).toMatch(UUID);
  expect(renderHook(() => useRequestId()).result.current).not.toBe(id);
});

// randomUUID yalnızca https ve localhost'ta vardır.
test('randomUUID varsa o kullanılır', () => {
  const own = Object.getOwnPropertyDescriptor(window, 'crypto');
  Object.defineProperty(window, 'crypto', { configurable: true, value: { randomUUID: () => 'tarayicidan' } });
  expect(renderHook(() => useRequestId()).result.current).toBe('tarayicidan');
  if (own) Object.defineProperty(window, 'crypto', own);
  else delete window.crypto;
});
