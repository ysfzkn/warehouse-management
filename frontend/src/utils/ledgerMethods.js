/** Paranın geldiği ya da gittiği yollar; taksit tahsilatı bunlarla ödenir. */
export const METHODS = { CASH: 'Nakit', CARD: 'Kredi kartı', TRANSFER: 'Havale' };

/** Tahsilatta paranın girdiği yer. */
export const COLLECTION_PLACES = { ...METHODS, CASH: 'Kasa' };

/** Satışta parası sonra tahsil edilen taksitli satış da vardır. */
export const SALE_METHODS = { ...METHODS, INSTALMENT: 'Taksitli' };

/** Giderde havale dışında hesaptan çıkan ödeme de vardır: senet, otomatik ödeme. */
export const EXPENSE_METHODS = { ...METHODS, BANK: 'Bankadan ödenen' };

/** Kayıtlarda geçen bütün ödeme şekilleri. */
export const ALL_METHODS = { ...SALE_METHODS, ...EXPENSE_METHODS };
