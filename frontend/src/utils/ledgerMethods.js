/** Paranın geldiği ya da gittiği yollar: gider ve taksit tahsilatı bunlarla ödenir. */
export const METHODS = { CASH: 'Nakit', CARD: 'Kredi kartı', TRANSFER: 'Havale' };

/** Satışta parası sonra tahsil edilen taksitli satış da vardır. */
export const SALE_METHODS = { ...METHODS, INSTALMENT: 'Taksitli' };
