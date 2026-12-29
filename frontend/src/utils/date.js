/**
 * Calendar-date helpers for `<input type="date">`, which speaks yyyy-MM-dd in the user's own
 * timezone.
 *
 * The trap this exists to avoid: `new Date().toISOString()` converts to UTC first, so in +03 any
 * evening after 21:00 reports tomorrow's date. Shifting by the offset before formatting keeps the
 * value on the day the user is actually having.
 */
export const todayIsoDate = () => {
  const now = new Date();
  return new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
};

/**
 * Formats a yyyy-MM-dd value for display. Parsed at midday on purpose — parsing "2026-08-27" as a
 * bare date makes it UTC midnight, which renders as the 26th anywhere west of Greenwich.
 */
export const formatIsoDateTr = (value) =>
  value ? new Date(value + 'T12:00:00').toLocaleDateString('tr-TR') : '';

/** "2026-12-28", -1 → "2026-12-27". UTC'de hesaplanır ki yaz saati geçişi günü kaydırmasın. */
export const shiftIsoDate = (value, days) => {
  const date = new Date(`${value}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
};

/** Yılı da tamamlanmış bir gün mü; tarih alanı yıl yazılırken "0002-12-15" gibi değerler verir. */
export const isWrittenDate = (value) => /^2\d{3}-\d{2}-\d{2}$/.test(value);

/** Takvimde olan, tam yazılmış bir gün mü; "2026-02-30" değildir. */
export const isRealDay = (value) =>
  isWrittenDate(value) && !Number.isNaN(Date.parse(`${value}T00:00:00Z`)) && shiftIsoDate(value, 0) === value;

/** today'in ayı, ilk gününden today'e kadar. */
export const monthToDate = (today) => ({ from: `${today.slice(0, 7)}-01`, to: today });

/**
 * Aralık tek bir ayın tamamıysa adı: "Aralık", başka yılda "Aralık 2025"; değilse null. İçinde
 * bulunulan ay bugüne kadarıyla da tamamdır.
 */
export const monthName = ({ from, to }, today) => {
  const month = from.slice(0, 7);
  // Ayın ilk gününden 31 gün sonrası her zaman sonraki aydadır.
  const lastDay = shiftIsoDate(`${shiftIsoDate(`${month}-01`, 31).slice(0, 7)}-01`, -1);
  const whole = to === lastDay || (to === today && to.startsWith(month));
  if (from !== `${month}-01` || !whole) return null;
  return new Date(`${from}T12:00:00`).toLocaleDateString('tr-TR', {
    month: 'long',
    year: from.slice(0, 4) === today.slice(0, 4) ? undefined : 'numeric',
  });
};

/** { from, to } aralığı ters mi. Boş uç "süzgeç yok" demektir, ters sayılmaz. */
export const isReversedRange = ({ from, to }) => !!from && !!to && from > to;

/** "2026-12-25" → "25 Ara"; today'in yılından başka yılda yılı da yazar: "25 Ara 2025". */
export const formatShortDayTr = (value, today) =>
  new Date(`${value}T12:00:00`).toLocaleDateString('tr-TR', {
    day: 'numeric',
    month: 'short',
    year: value.slice(0, 4) === today.slice(0, 4) ? undefined : 'numeric',
  });

/** "2026-12-28" → "28 Aralık Pazartesi" */
export const formatDayTr = (value) =>
  new Date(`${value}T12:00:00`).toLocaleDateString('tr-TR', {
    day: 'numeric',
    month: 'long',
    weekday: 'long',
  });
