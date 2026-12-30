import { netOf } from './ledgerCommission';
import { formatTRY } from './money';

/** Banka ödemelerinin ortak hesapları ve kuralları. */

/** Kuruşla toplanır ki kayan nokta artığı beklenen toplamı bozmasın. */
export const sumAmounts = (amounts) =>
  amounts.reduce((total, amount) => total + Math.round(amount * 100), 0) / 100;

/** Ödemenin kapattığı satışların toplamı: hesaba geçen + banka kesintisi + düşülen iade. */
export const settlementGross = ({ amount, commission, refundDeducted }) =>
  sumAmounts([amount, commission, refundDeducted]);

/** { commission: 650.5, rate: 1.68 } → "₺650,50 (%1,68)"; settlementPreview sonucuyla çalışır. */
export const commissionText = ({ commission, rate }) =>
  commission > 0
    ? `${formatTRY(commission)} (%${rate.toLocaleString('tr-TR', { maximumFractionDigits: 2 })})`
    : formatTRY(0);

/** Aynı kesinti listelerde: hesaptan eksilen para olduğu için eksiyle yazılır. */
export const deductionText = (preview) =>
  preview.commission > 0 ? `-${commissionText(preview)}` : formatTRY(0);

const hasCommission = ({ expectedCommission }) =>
  expectedCommission !== null && expectedCommission !== undefined;

/**
 * Seçilenlerden hesaba geçmesi beklenen: { net, missing }. missing, kesintisi girilmediği için
 * tutarı tam sayılan kayıtların sayısıdır. Hiçbirinde kesinti yoksa tahmin de yoktur, null döner.
 */
export const expectedPayout = (sales) =>
  sales.some(hasCommission)
    ? {
        net: sumAmounts(sales.map(netOf)),
        missing: sales.filter((sale) => !hasCommission(sale)).length,
      }
    : null;

const isCollection = ({ type }) => type === 'INSTALMENT_COLLECTION';

/** "3 satış", "2 satış ve 1 taksit tahsilatı"; bekleyenlerin ikisi de kart parasıdır. */
export const countText = (sales) => {
  const collections = sales.filter(isCollection).length;
  const others = sales.length - collections;
  return [
    (others > 0 || !collections) && `${others} satış`,
    collections > 0 && `${collections} taksit tahsilatı`,
  ]
    .filter(Boolean)
    .join(' ve ');
};

/** Ödemeye seçilebilen satış: mağazasını yönettiği. Devreden alacağın mağazası yoktur, yöneticinindir. */
export const canSettle =
  (me) =>
  ({ branchId }) =>
    me.admin || me.levels[branchId] === 'MANAGE';

const UNNAMED = {
  OPENING_RECEIVABLE: 'Devreden banka alacağı',
  INSTALMENT_COLLECTION: 'Taksit tahsilatı',
};

/** Bekleyen satışın listede görünen adı. Taksit tahsilatı müşterisinin adıyla tanınır. */
export const saleTitle = (sale) => {
  const { type, description, customerName } = sale;
  if (isCollection(sale) && customerName) return `${customerName}, taksit tahsilatı`;
  return [description, customerName].filter(Boolean).join(', ') || (UNNAMED[type] ?? 'Satış');
};
