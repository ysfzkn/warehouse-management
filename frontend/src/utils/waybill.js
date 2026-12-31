/** Yazılan miktar; boş ya da geçersizse 0. Dökümün toplamı yalnızca gerçekten girilecek adedi sayar. */
const unitsOf = ({ quantity }) => {
  const units = Number(quantity);
  return Number.isFinite(units) && units > 0 ? units : 0;
};

/** Dökümün özeti: lines kalem, units toplam adet, missing miktarı henüz yazılmamış kalem. */
export const waybillTotals = (items) => ({
  lines: items.length,
  units: items.reduce((sum, item) => sum + unitsOf(item), 0),
  missing: items.filter((item) => unitsOf(item) === 0).length,
});

export const isWaiting = (item) => unitsOf(item) === 0;

export const formatCount = (count) => count.toLocaleString('tr-TR');
