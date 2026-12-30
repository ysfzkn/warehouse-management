/** Taksit planının hesapları. Tutarlar kuruşla bölünür; artan kuruş son taksite eklenir. */

export const MAX_INSTALMENTS = 60;

/** Aynı günün months ay sonrası; o gün kısa ayda yoksa ayın son günü. */
export const addMonths = (date, months) => {
  const [year, month, day] = date.split('-').map(Number);
  const lastDay = new Date(Date.UTC(year, month + months, 0)).getUTCDate();
  return new Date(Date.UTC(year, month - 1 + months, Math.min(day, lastDay))).toISOString().slice(0, 10);
};

/** amount'u count taksite böler; vadeler ilk vadenin gününe göre aydan aya yürür. */
export const splitInstalments = (amount, count, firstDueDate) => {
  const total = Math.round(amount * 100);
  const each = Math.floor(total / count);
  return Array.from({ length: count }, (_, index) => ({
    dueDate: addMonths(firstDueDate, index),
    amount: (index === count - 1 ? total - each * (count - 1) : each) / 100,
  }));
};
