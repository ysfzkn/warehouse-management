import axios from 'axios';
import { ledgerApi, errorMessage } from '../ledgerApi';

jest.mock('axios', () => ({
  __esModule: true,
  default: { get: jest.fn(), post: jest.fn(), put: jest.fn() },
}));

const BASE = '/api/admin/gunluk';

beforeEach(() => {
  ['get', 'post', 'put'].forEach((verb) => axios[verb].mockResolvedValue({ data: { from: verb } }));
});

describe('ledgerApi', () => {
  test('liste, sayfa bilgisi ve toplamlarla birlikte döner', async () => {
    const page = { content: [{ id: 1 }], totalPages: 3, metadata: { totals: { sales: 10 } } };
    axios.get.mockResolvedValue({ data: page });
    const params = { type: 'BANK_SETTLEMENT', bankId: 2, page: 1 };

    await expect(ledgerApi.entries(params)).resolves.toEqual(page);
    expect(axios.get).toHaveBeenCalledWith(`${BASE}/entries`, { params });
  });

  test.each([
    ['me', '/me'],
    ['setup', '/setup'],
    ['pending', '/pending'],
    ['grants', '/grants'],
    ['creators', '/entries/creators'],
  ])('%s', async (name, path) => {
    await expect(ledgerApi[name]()).resolves.toEqual({ from: 'get' });
    expect(axios.get).toHaveBeenCalledWith(BASE + path, { params: undefined });
  });

  test.each([
    ['day', [{ date: '2026-12-28', branchId: 3 }], '/day', { date: '2026-12-28', branchId: 3 }],
    ['expenseSummary', [{ from: '2026-12-01' }], '/expenses/summary', { from: '2026-12-01' }],
    ['entryHistory', [7], '/entries/7/history', undefined],
    ['settlement', [7], '/settlements/7', undefined],
  ])('%s okur', async (name, args, path, params) => {
    await ledgerApi[name](...args);
    expect(axios.get).toHaveBeenCalledWith(BASE + path, { params });
  });

  const body = { reason: 'yanlış', version: 2 };
  test.each([
    ['createEntry', [body], 'post', '/entries'],
    ['updateEntry', [7, body], 'put', '/entries/7'],
    ['cancelEntry', [7, body], 'post', '/entries/7/cancel'],
    ['closeDay', [body], 'post', '/closings'],
    ['reopenDay', [7, body], 'post', '/closings/7/reopen'],
    ['settle', [body], 'post', '/settlements'],
    ['cancelSettlement', [7, body], 'post', '/settlements/7/cancel'],
    ['saveGrant', [body], 'put', '/grants'],
  ])('%s yazar', async (name, args, verb, path) => {
    await expect(ledgerApi[name](...args)).resolves.toEqual({ from: verb });
    expect(axios[verb]).toHaveBeenCalledWith(BASE + path, body);
  });

  test.each([
    ['saveBranch', '/branches'],
    ['saveRegister', '/registers'],
    ['saveBank', '/banks'],
    ['saveCategory', '/categories'],
  ])('%s: id yoksa ekler, varsa düzeltir', async (name, path) => {
    await ledgerApi[name]({ name: 'Merkez' });
    expect(axios.post).toHaveBeenCalledWith(BASE + path, { name: 'Merkez' });
    await ledgerApi[name]({ id: 4, name: 'Merkez', active: false });
    expect(axios.put).toHaveBeenCalledWith(`${BASE}${path}/4`, { name: 'Merkez', active: false });
  });
});

describe('errorMessage', () => {
  test('sunucunun söylediğini gösterir', () => {
    const data = { errorCode: 'LEDGER_001', message: 'Bu kasanın günü kapalı.' };
    expect(errorMessage({ response: { status: 409, data } })).toBe('Bu kasanın günü kapalı.');
  });

  test('errorCode taşımayan 403 oturumla ilgilidir', () => {
    // index.js'teki yakalayıcı gövdesiz yanıta "Bir hata oluştu" yazar; sebebi o metin söylemez.
    const err = { response: { status: 403, data: { message: 'Bir hata oluştu' } } };
    expect(errorMessage(err)).toMatch(/yeniden giriş yapın/);
  });

  test('yanıt hiç gelmediyse bağlantıyı söyler', () => {
    expect(errorMessage(new Error('Network Error'))).toMatch(/Sunucuya ulaşılamadı/);
  });
});
