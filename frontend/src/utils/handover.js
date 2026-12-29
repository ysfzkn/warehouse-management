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

/** {@link claimsInWarehouse} adetlerinden hâlâ ayrılmış duranlar; teslimde düşmüş mal rafta yoktur. */
export const reservedClaimsInWarehouse = (suggestion, warehouseName) =>
  claimsInWarehouse(
    {
      lines: (suggestion?.lines || []).map((line) => ({
        ...line,
        remaining: line.remaining - (line.deductedByOrder || 0),
      })),
    },
    warehouseName
  );

/** Siparişin kendi tesliminde stoktan düşmüş adetler, ürün numarasıyla. Makbuz bunları depoya bakmadan karşılar. */
export const unitsDeductedByOrder = (suggestion) => {
  const units = {};
  (suggestion?.lines || []).forEach((line) => {
    units[line.productId] = (units[line.productId] || 0) + (line.deductedByOrder || 0);
  });
  return units;
};

/** Eksik ürünü aynı depodan ayırmış siparişler, her biri oradaki payıyla (`units`). */
export const ordersHolding = ({ productId, warehouseName }, suggestions) =>
  suggestions
    .map((suggestion) => ({
      ...suggestion,
      units: reservedClaimsInWarehouse(suggestion, warehouseName)[productId] || 0,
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

/** Sunucudaki SlipStockDecision: kalem stoktan düşer ya da yalnızca makbuza yazılır. */
export const DEDUCT = 'DEDUCT';
export const RECORD_ONLY = 'RECORD_ONLY';

const PAPER_SLIP_ALREADY_ENTERED = 'TRANSFER_012';
const SLIP_STOCK_DECISION_REQUIRED = 'TRANSFER_013';

/** Fiş bu depo için zaten girilmişse sunucunun açıklaması, değilse `undefined`. */
export const duplicateSlipMessage = (error) =>
  error?.response?.data?.errorCode === PAPER_SLIP_ALREADY_ENTERED ? error.response.data.message : undefined;

export const isSlipDecisionRequired = (error) =>
  error?.response?.data?.errorCode === SLIP_STOCK_DECISION_REQUIRED;

/** Fiş numarasının sorunu; yoksa boş. Sunucu yalnızca harf ve rakamları karşılaştırır. */
export const slipNoProblem = (slipNo) => {
  if (!slipNo.trim()) return 'Fiş numarasını yazın.';
  return /[\p{L}\p{N}]/u.test(slipNo) ? '' : 'Fiş numarası en az bir harf ya da rakam içermeli.';
};

/** Makbuz kaleminin formdaki kimliği; depoda kaydı olmayan ürünün satır numarası yoktur. */
export const lineIdOf = (line) => (line.stockId == null ? `product-${line.productId}` : String(line.stockId));

/**
 * Kalemlerin stoğa ne yapacağı; sunucu da bu sırayla eşleştirir. Siparişin tesliminde düşmüş adet
 * (`deductedByOrder`) önce stoktan düşecek kalemlere, artanı yalnızca makbuza yazılanlara sayılır.
 * Ürünün tamamı teslimde düşmüşse seçim kilitlidir (`locked`).
 *
 * @param deducted {@link unitsDeductedByOrder}
 * @param slipStock elle fişin düzeltmeleri ve seçimleri (useSlipStock)
 */
export const planLines = (items, deducted, slipStock) => {
  const written = {};
  items.forEach((item) => {
    written[item.productId] = (written[item.productId] || 0) + item.quantity;
  });
  const lines = items.map((item) => {
    const locked = deducted[item.productId] > 0 && written[item.productId] <= deducted[item.productId];
    const stockDecision = locked ? RECORD_ONLY : slipStock.decisionOf(lineIdOf(item), item.productId);
    const asked = !locked && slipStock.correctionsOf(item.productId).length > 0;
    return { ...item, locked, stockDecision, undecided: asked && !stockDecision };
  });
  const left = { ...deducted };
  const match = (line) => {
    line.deductedByOrder = Math.min(line.quantity, left[line.productId] || 0);
    left[line.productId] -= line.deductedByOrder;
    line.leaving = line.stockDecision === RECORD_ONLY ? 0 : line.quantity - line.deductedByOrder;
  };
  lines.filter((line) => line.stockDecision !== RECORD_ONLY).forEach(match);
  lines.filter((line) => line.stockDecision === RECORD_ONLY).forEach(match);
  return lines;
};

/**
 * Düzeltilen makbuzun her satırının stoğa etkisi. Makbuzdaki adedin hepsi stoktan bu makbuzla
 * düşmüş değildir: siparişin tesliminde düşmüş ya da yalnızca makbuza yazılmış adet azaltılınca
 * stoğa dönmez. Hesap sunucudaki düzeltmenin (updateHandoverContents) sırasını izler.
 *
 * Satır başına: `before` ve `after` stoktan düşmüş adet, `silentBefore` ve `silentAfter` stoğa
 * dokunmadan yazılmış adet, `added` stoktan düşecek yeni adet, `asked` elle fişte bu yeni adet için
 * stok seçimi gerektiği, `matched` eklenen adedin siparişin tesliminde düşmüş kısmı.
 *
 * @param sameWarehouse makbuz deposunda kalıyor; kalemler kendi satırlarındadır
 * @param decisionOf satırın stok seçimi
 * @param orderShare bağlı siparişin henüz hiçbir sevkiyata yazılmamış adetleri (sipariş önerisi)
 * @param fromPaperSlip fiş geçmişteki çıkışı anlatır, eklenen adet önce siparişin teslimiyle eşleşir;
 * fişi olmayan makbuzda önce hâlâ ayrılmış duran malla
 */
export const planCorrection = (
  lines,
  sameWarehouse,
  decisionOf,
  { orderShare = null, fromPaperSlip = false } = {}
) => {
  const closed = {};
  const deducted = {};
  const reserved = {};
  (orderShare?.lines || []).forEach((line) => {
    const units = line.remaining - (line.deductedByOrder || 0);
    reserved[line.productId] = (reserved[line.productId] || 0) + units;
  });
  const raised = {};
  lines.forEach((line) => {
    const change = (line.removed ? 0 : Number(line.quantity) || 0) - (line.originalQuantity || 0);
    raised[line.productId] = (raised[line.productId] || 0) + change;
  });
  const delivered = unitsDeductedByOrder(orderShare);
  Object.keys(delivered).forEach((productId) => {
    delivered[productId] = Math.max(0, Math.min(delivered[productId], raised[productId] || 0));
  });
  const take = (pool, productId, wanted) => {
    const taken = Math.min(wanted, pool[productId] || 0);
    pool[productId] = (pool[productId] || 0) - taken;
    return taken;
  };
  const plans = lines.map((line) => {
    const wanted = line.removed ? 0 : Number(line.quantity) || 0;
    const written = line.deductedByOrder || 0;
    const share = Math.max(0, (line.orderQuantity || 0) - written);
    const stays = sameWarehouse && line.original;
    const kept = stays ? Math.min(wanted, share) : 0;
    const byOrder = stays ? Math.min(wanted - kept, written) : 0;
    closed[line.productId] = (closed[line.productId] || 0) + share - kept;
    deducted[line.productId] = (deducted[line.productId] || 0) + written - byOrder;
    return { line, stays, byOrder, left: wanted - kept - byOrder, wanted };
  });
  return plans.map(({ line, stays, byOrder, left, wanted }) => {
    const { productId, untouchedQuantity: untouched = 0, deductedByOrder = 0, originalQuantity } = line;
    const moved = take(closed, productId, left);
    const movedDeducted = take(deducted, productId, left - moved);
    const extra = left - moved - movedDeducted;
    const fromReserved = fromPaperSlip ? 0 : take(reserved, productId, extra);
    const matched = take(delivered, productId, extra - fromReserved);
    const deductedByDelivery = byOrder + movedDeducted + matched;
    const before = originalQuantity - deductedByOrder - untouched;
    const rest = wanted - deductedByDelivery;
    const neverLeft = stays && untouched > 0 && before === 0;
    const recorded = !stays ? 0 : neverLeft ? rest : Math.min(untouched, rest);
    const added = Math.max(0, rest - recorded - (stays ? before : 0));
    const chosen = added > 0 && decisionOf(line) === RECORD_ONLY ? added : 0;
    return {
      before,
      after: rest - recorded - chosen,
      silentBefore: deductedByOrder + untouched,
      silentAfter: deductedByDelivery + recorded + chosen,
      added,
      asked: added > 0 && !(stays && untouched > 0),
      matched,
    };
  });
};
