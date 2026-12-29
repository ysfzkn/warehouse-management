/**
 * Depo çıkışının saf hesapları. Kullanılabilir adet ve sipariş kararı kuralları sunucudakiyle
 * aynıdır; form farklı hesaplarsa kullanıcı ancak kayıtta reddedilen bir makbuz doldurur.
 *
 * Sipariş seçimi üç değer alır: `null` (karar verilmedi), `{orderId}` ya da `{declined: true}`.
 */

/** Sunucudaki ErrorCode.STOCK_SHORTAGE_CONFIRMATION_REQUIRED. */
const SHORTAGE_CONFIRMATION_REQUIRED = 'STOCK_006';

/** Ürünün depoda kaydı yoksa kullanılan satır; numarası kayıt sırasında sunucuda oluşur. */
export const unopenedRow = (product, warehouse) => ({
  id: null,
  quantity: 0,
  reservedQuantity: 0,
  consignedQuantity: 0,
  product,
  warehouse,
});

/** Kalem bu stok satırından mı çıkıyor? Numarasız kalem, ürünün henüz açılmamış satırındandır. */
export const isFromRow = (line, stock) =>
  line.stockId == null
    ? stock.id == null && String(line.productId) === String(stock.product?.id)
    : String(line.stockId) === String(stock.id);

/**
 * Stok satırından daha kaç adet çıkabileceği: stok − rezerve − emanete ayrılan − makbuza eklenen,
 * artı bağlanan siparişin payı. Eksi çıkabilir. Pay, satırın rezervesini aşamaz: rezerve elle
 * düşürüldüyse o adet zaten serbest sayılmıştır.
 */
export const availableAfterClaim = (stock, items, claimsByProductId) => {
  const reserved = stock.reservedQuantity || 0;
  const claim = Math.min(claimsByProductId[stock.product?.id] || 0, reserved);
  const added = items.filter((item) => isFromRow(item, stock)).reduce((sum, item) => sum + item.quantity, 0);
  return (stock.quantity || 0) - reserved - (stock.consignedQuantity || 0) + claim - added;
};

/** Emanet depodaki mal belli bir müşterinindir; oradan eksiğe düşülemez. */
export const allowsShortage = (warehouse) => Boolean(warehouse) && warehouse.warehouseType !== 'EMANET_DEPO';

/** Çıkmak istenen adedin stoğa yetmeyen kısmı; satırda önceden duran eksi yeniden sayılmaz. */
export const unitsShort = (available, quantity) => Math.max(0, quantity - Math.max(0, available));

/** Sunucu eksik için onay istediyse eksikler, başka bir hataysa `null`. */
export const shortagesOf = (error) => {
  const data = error?.response?.data;
  return data?.errorCode === SHORTAGE_CONFIRMATION_REQUIRED && data.shortages?.length > 0
    ? data.shortages
    : null;
};

/** Kullanıcının gördüğü eksiklerin onayı; sunucu daha büyük bir eksik bulursa yeniden sorar. */
export const toAcknowledgements = (shortages) =>
  shortages.map(({ productId, shortage }) => ({ productId, quantity: shortage }));

/** Rafta duran ama başkasına ayrıldığı için bu çıkışın alamadığı adet. */
export const unitsHeld = ({ onShelf, available }) => Math.max(0, onShelf - Math.max(0, available));

/** Önerilen siparişin bu depodaki payları, ürün numarasıyla. Depo adları tekildir. */
export const claimsInWarehouse = (suggestion, warehouseName) => {
  const claims = {};
  (suggestion?.lines || [])
    .filter((line) => line.warehouseName === warehouseName)
    .forEach((line) => {
      claims[line.productId] = (claims[line.productId] || 0) + line.remaining;
    });
  return claims;
};

/** Eksik ürünü aynı depodan ayırmış siparişler, her biri oradaki payıyla (`units`). */
export const ordersHolding = ({ productId, warehouseName }, suggestions) =>
  suggestions
    .map((suggestion) => ({
      ...suggestion,
      units: claimsInWarehouse(suggestion, warehouseName)[productId] || 0,
    }))
    .filter((order) => order.units > 0);

/**
 * Ayrılmış malın, verilen siparişlerin tutmadığı kısmı: ileri tarihli çıkış, yoldaki transfer ya da
 * kaynağı bilinmeyen rezerve. Raftakinden fazlası ayrılmışsa `available` eksidir, o da sayılır.
 */
export const unitsHeldElsewhere = ({ onShelf, available }, orders) =>
  Math.max(0, onShelf - available - orders.reduce((sum, order) => sum + order.units, 0));

export const phoneMatchedIds = (suggestions) =>
  suggestions.filter((suggestion) => suggestion.phoneMatches).map((suggestion) => suggestion.orderId);

/** Telefonu eşleşen sipariş varken karar zorunludur; bağlamamak da bir karardır. */
export const needsOrderDecision = (suggestions, selection) =>
  !selection && suggestions.some((suggestion) => suggestion.phoneMatches);

/**
 * Öneriler yenilenince verilmiş karar hâlâ geçerliyse onu, değilse `null` döndürür.
 *
 * @param matchedWhenDecided karar verilirken telefonu eşleşen siparişler
 * @param phoneKnown telefon tam mı; yazılırken eşleşme kaybolmuş sayılmaz
 */
export const keepSelection = (selection, matchedWhenDecided, suggestions, phoneKnown) => {
  if (!selection) return null;
  const matched = phoneMatchedIds(suggestions);
  const newMatch = matched.some((id) => !matchedWhenDecided.includes(id));
  if (selection.declined) return newMatch ? null : selection;
  const order = suggestions.find((suggestion) => suggestion.orderId === selection.orderId);
  if (!order || !order.linkable) return null;
  if (!phoneKnown || order.phoneMatches) return selection;
  const lostMatch = matchedWhenDecided.includes(order.orderId);
  return lostMatch || newMatch ? null : selection;
};
