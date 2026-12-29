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

/** Ödemeye seçilebilen satış: mağazasını yönettiği. Devreden alacağın mağazası yoktur, yöneticinindir. */
export const canSettle =
  (me) =>
  ({ branchId }) =>
    me.admin || me.levels[branchId] === 'MANAGE';

/** Bekleyen satışın listede görünen adı. */
export const saleTitle = ({ type, description }) =>
  description || (type === 'OPENING_RECEIVABLE' ? 'Devreden banka alacağı' : 'Satış');
