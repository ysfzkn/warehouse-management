/** Kart kesintisi; kayan nokta artığı kalmasın diye kuruşla hesaplanır. */

/** Tutarın yüzde rate'i: 10000, 1.99 → 199 */
export const commissionOf = (amount, rate) => Math.round((Math.round(amount * 100) * rate) / 100) / 100;

/** Kesintinin oranı, iki ondalık: 10000, 199 → 1.99 */
export const rateOf = (amount, commission) =>
  amount > 0 ? Math.round((commission / amount) * 10000) / 100 : 0;

/** Hesaba geçecek; kesinti girilmediyse tutarın kendisi. */
export const netOf = ({ amount, expectedCommission }) =>
  (Math.round(amount * 100) - Math.round((expectedCommission ?? 0) * 100)) / 100;
