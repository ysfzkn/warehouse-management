/**
 * Depo çıkışının saf hesapları. Kullanılabilir adet ve sipariş kararı kuralları sunucudakiyle
 * aynıdır; form farklı hesaplarsa kullanıcı ancak kayıtta reddedilen bir makbuz doldurur.
 *
 * Sipariş seçimi üç değer alır: `null` (karar verilmedi), `{orderId}` ya da `{declined: true}`.
 */

/**
 * Stok satırından daha kaç adet çıkabileceği: stok − rezerve − emanete ayrılan − makbuza eklenen,
 * artı bağlanan siparişin payı. Eksi çıkabilir. Pay, satırın rezervesini aşamaz: rezerve elle
 * düşürüldüyse o adet zaten serbest sayılmıştır.
 */
export const availableAfterClaim = (stock, items, claimsByProductId) => {
  const reserved = stock.reservedQuantity || 0;
  const claim = Math.min(claimsByProductId[stock.product?.id] || 0, reserved);
  const added = items
    .filter((item) => String(item.stockId) === String(stock.id))
    .reduce((sum, item) => sum + item.quantity, 0);
  return (stock.quantity || 0) - reserved - (stock.consignedQuantity || 0) + claim - added;
};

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
