import { monthToDate, shiftIsoDate } from './date';

/** Hazır dönemler. Hiçbiri bugünü aşmaz; rangeOf(today) → { from, to }. */
export const PERIODS = {
  today: { label: 'Bugün', rangeOf: (today) => ({ from: today, to: today }) },
  week: { label: 'Son 7 gün', rangeOf: (today) => ({ from: shiftIsoDate(today, -6), to: today }) },
  month: { label: 'Bu ay', rangeOf: monthToDate },
  lastMonth: {
    label: 'Geçen ay',
    rangeOf: (today) => {
      const lastDay = shiftIsoDate(monthToDate(today).from, -1);
      return { from: monthToDate(lastDay).from, to: lastDay };
    },
  },
  year: { label: 'Bu yıl', rangeOf: (today) => ({ from: `${today.slice(0, 4)}-01-01`, to: today }) },
};
