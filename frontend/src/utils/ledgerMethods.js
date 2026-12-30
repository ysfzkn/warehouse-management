/** Paranın geldiği ya da gittiği yollar. */
export const METHODS = { CASH: 'Nakit', CARD: 'Kredi kartı', TRANSFER: 'Havale' };

/** Satışta parası sonra tahsil edilen taksitli satış da vardır. */
export const SALE_METHODS = { ...METHODS, INSTALMENT: 'Taksitli' };

/** Giderde hesaptan çıkan her ödeme (havale, otomatik ödeme, senet) tek seçenektir. */
export const EXPENSE_METHODS = { ...METHODS, TRANSFER: 'Bankadan ödenen' };

/** Kaydın ödeme şeklinin adı: hesaptan ödenen gider "Havale" diye yazılmaz. */
export const methodName = ({ type, method }) => (type === 'EXPENSE' ? EXPENSE_METHODS : SALE_METHODS)[method];
