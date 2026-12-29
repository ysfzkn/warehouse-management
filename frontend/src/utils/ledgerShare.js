/** Tutarın toplamdaki payı: "%95,2". */
export const shareText = (amount, total) => {
  const share = (amount / total) * 100;
  return share < 0.1 ? '%0,1’den az' : `%${share.toLocaleString('tr-TR', { maximumFractionDigits: 1 })}`;
};
