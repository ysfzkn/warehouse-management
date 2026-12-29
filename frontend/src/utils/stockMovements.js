/**
 * Stok olayını denetim kaydı biçimine çevirir. Sipariş teslimi ve müşteri iadesi stoğu
 * değiştirirken denetim kaydı değil stok olayı yazar; kullanıcı ikisini tek geçmişte görmelidir.
 */
const toLog = (event) => ({
  // İki tablonun numaraları çakışabilir.
  id: `event-${event.id}`,
  action: event.newValue < event.oldValue ? 'STOCK_REMOVE' : 'STOCK_ADD',
  username: event.orderNumber ? `Sipariş ${event.orderNumber}` : 'Sistem',
  createdAt: event.createdAt,
  details: `${event.sourceDetail || 'Stok değişti'} | Stok: ${event.oldValue} → ${event.newValue}`,
});

/** Denetim kayıtları ile stok olayları tek listede, en yeniden geriye. */
export const mergeStockMovements = (logs, events) =>
  [...logs, ...events.map(toLog)].sort((a, b) => new Date(b.createdAt) - new Date(a.createdAt));
