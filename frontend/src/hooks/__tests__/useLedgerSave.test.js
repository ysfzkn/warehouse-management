import { act, renderHook } from '@testing-library/react';
import { useLedgerSave } from '../useLedgerSave';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const onClose = jest.fn();
const onReload = jest.fn();
const open = () => renderHook(() => useLedgerSave({ onClose, onReload })).result;
const failure = (status, errorCode) => ({ response: { status, data: { errorCode, message: 'Sebep.' } } });

// Düğme kilidi bir sonraki çizimde gelir; hızlı çift tıklama ondan önce yetişebilir.
test('ekran yeniden çizilmeden gelen ikinci gönderim yok sayılır', async () => {
  const form = open();
  const request = jest.fn(async () => 'kayıt');
  let results;
  await act(async () => {
    results = await Promise.all([form.current.save(request), form.current.save(request)]);
  });
  expect(request).toHaveBeenCalledTimes(1);
  expect(results).toEqual(['kayıt', null]);
  expect(form.current.busy).toBe(false);
});

test.each([
  ['yanıt gelmediyse', new Error('Network Error'), true],
  ['ara sunucu zaman aşımı döndüyse', failure(504), true],
  ['sunucu reddettiyse', failure(409, 'LEDGER_002'), false],
])('%s kapatınca sayfa verisi doğru durumda yenilenir', async (_, err, reloads) => {
  const form = open();
  await act(async () => void (await form.current.save(() => Promise.reject(err))));
  expect(form.current.error).toBeTruthy();
  expect(form.current.mayBeSaved()).toBe(reloads);
  act(() => form.current.close());
  expect(onClose).toHaveBeenCalledTimes(1);
  expect(onReload).toHaveBeenCalledTimes(reloads ? 1 : 0);
});

test.each([
  ['LEDGER_004', [['Sebep.']]],
  ['CONCURRENT_MODIFICATION', [['Sebep.']]],
  ['LEDGER_003', []],
])('%s gelince güncel hâlini yükleme çağrıları: %j', async (code, calls) => {
  const form = open();
  const onStale = jest.fn();
  await act(
    async () => void (await form.current.save(() => Promise.reject(failure(409, code)), { onStale }))
  );
  expect(onStale.mock.calls).toEqual(calls);
});
