import axios from 'axios';

/** Günlük modülünün HTTP çağrıları. Hepsi yanıtın gövdesini döndürür. */
const BASE = '/api/admin/gunluk';

const read = (path, params) => axios.get(BASE + path, { params }).then((res) => res.data);
const add = (path, body) => axios.post(BASE + path, body).then((res) => res.data);
const change = (path, body) => axios.put(BASE + path, body).then((res) => res.data);

/** id taşıyan tanım düzeltilir, taşımayan eklenir. */
const save =
  (path) =>
  ({ id, ...body }) =>
    id ? change(`${path}/${id}`, body) : add(path, body);

export const ledgerApi = {
  me: () => read('/me'),
  setup: () => read('/setup'),

  /** { date, branchId? } */
  day: (params) => read('/day', params),
  /** Sayfalı yanıtın tamamı: content, totalPages, totalElements, metadata.totals... */
  entries: (params) => read('/entries', params),
  /** "Giren kişi" süzgecinin adları. */
  creators: () => read('/entries/creators'),
  createEntry: (entry) => add('/entries', entry),
  updateEntry: (id, entry) => change(`/entries/${id}`, entry),
  /** { reason, version } */
  cancelEntry: (id, body) => add(`/entries/${id}/cancel`, body),
  entryHistory: (id) => read(`/entries/${id}/history`),
  /** İşlem kayıtları, sayfalı: kim, ne zaman, neyi değiştirdi. Yalnızca mağaza yönetene açıktır. */
  audit: (params) => read('/audit', params),
  auditPeople: () => read('/audit/people'),
  /** { checked, entries: [{ id, version }] } → { updated, skipped } */
  checkEntries: (body) => add('/entries/check', body),
  /** Daha önce yazılmış müşteriler: [{ name, phone }]; en az iki harfle aranır. */
  customers: (q) => read('/customers', { q }),

  /** Taksit planları, sayfalı. { state, q?, branchId?, page?, size? }; metadata.totals toplamlardır. */
  plans: (params) => read('/plans', params),
  plan: (id) => read(`/plans/${id}`),
  /** { version, instalments: [{ dueDate, amount }] }; peşinat satırı gönderilmez. */
  reschedulePlan: (id, body) => change(`/plans/${id}/instalments`, body),
  /** { from?, to?, page?, size? } → { entry, direction } satırları; metadata.totals: in, out, balance, openingDate */
  bankMovements: (id, params) => read(`/banks/${id}/movements`, params),
  /** { from?, to?, branchId? } */
  expenseSummary: (params) => read('/expenses/summary', params),

  /** { registerId, date, counted, expected } */
  closeDay: (body) => add('/closings', body),
  /** { reason } */
  reopenDay: (closingId, body) => add(`/closings/${closingId}/reopen`, body),

  pending: () => read('/pending'),
  settle: (settlement) => add('/settlements', settlement),
  settlement: (id) => read(`/settlements/${id}`),
  /** { reason, version }; version ödemenin kendi hareketinindir. */
  cancelSettlement: (id, body) => add(`/settlements/${id}/cancel`, body),

  saveBranch: save('/branches'),
  saveRegister: save('/registers'),
  /** { branchId, name, keepHistory, version } */
  moveRegister: (id, body) => add(`/registers/${id}/move`, body),
  saveBank: save('/banks'),
  saveCategory: save('/categories'),
  grants: () => read('/grants'),
  /** { userId, branchId, level }; level null ise erişim kalkar. */
  saveGrant: (grant) => change('/grants', grant),
};

/** Kullanıcıya gösterilecek sebep. Backend'in message alanı esastır. */
export const errorMessage = (err) => {
  const response = err?.response;
  if (!response) return 'Sunucuya ulaşılamadı. Bağlantınızı kontrol edip yeniden deneyin.';
  // Oturum geçersizse sunucu gövdesiz 403 döner; Günlük'ün kendi reddi errorCode taşır.
  if (response.status === 403 && !response.data?.errorCode) {
    return 'Bu ekrana erişiminiz yok ya da oturumunuz sona erdi. Çıkış yapıp yeniden giriş yapın.';
  }
  return response.data?.message || 'İşlem tamamlanamadı. Yeniden deneyin.';
};

/** İşlemin sunucuda yapılıp yapılmadığı bilinmiyor: yanıt gelmedi ya da ara sunucu hata döndü. */
export const isUnanswered = (err) => !err?.response || err.response.status >= 500;

/** Kayıt yok ya da kişi artık göremiyor; sunucu ikisini ayırmaz. */
export const isMissing = (err) => err?.response?.data?.errorCode === 'RESOURCE_001';

/** Kayıt okunduktan sonra değişmiş; güncel hâli kullanıcıya gösterilmeden yeniden gönderilmez. */
export const isStale = (err) =>
  ['LEDGER_004', 'CONCURRENT_MODIFICATION'].includes(err?.response?.data?.errorCode);
