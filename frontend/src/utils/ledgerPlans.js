import { formatIsoDateTr, isRealDay, shiftIsoDate } from './date';
import { amountText, parseAmount } from './ledgerAmount';
import { SEARCH_LIMIT } from './ledgerFilters';
import { addMonths } from './ledgerInstalments';
import { sumAmounts } from './ledgerSettlements';
import { formatTRY } from './money';

/** Taksit planlarının süzgeçleri, yazıları ve vade düzenleme kuralları. */

/** Listenin süzgeçleri: GET /plans state değeri → düğmenin adı. */
export const PLAN_STATES = {
  OVERDUE: 'Gecikenler',
  DUE: 'Yaklaşanlar',
  OPEN: 'Açık',
  CLOSED: 'Kapanan',
};
export const DEFAULT_STATE = 'OPEN';

const numberIn = (params, name) => {
  const text = params.get(name) ?? '';
  return /^\d{1,15}$/.test(text) ? Number(text) : null;
};

/** Adresteki { state, q, branchId, page, planId }; anlaşılmayan değer hata vermeden düşer. */
export const readPlanAddress = (params, { branches }) => {
  const state = params.get('state');
  const branchId = numberIn(params, 'branchId');
  return {
    state: Object.keys(PLAN_STATES).includes(state) ? state : DEFAULT_STATE,
    q: (params.get('q') ?? '').trim().slice(0, SEARCH_LIMIT),
    branchId: branches.some(({ id }) => id === branchId) ? branchId : null,
    page: numberIn(params, 'page') ?? 0,
    planId: numberIn(params, 'plan') || null,
  };
};

export const writePlanAddress = ({ state, q, branchId, page, planId }) =>
  new URLSearchParams(
    Object.entries({ state: state === DEFAULT_STATE ? null : state, q, branchId, page, plan: planId })
      .filter(([, value]) => value)
      .map(([name, value]) => [name, String(value)])
  );

/** Neyin satıldığı; açıklaması yoksa planın türü. */
export const planTitle = ({ type, description }) =>
  description || (type === 'OPENING_INSTALMENT' ? 'Devreden taksit' : 'Taksitli satış');

/** Sıradaki vadenin durumu: "12 gün gecikti", "Bugün"; ileri tarihliyse boş. */
export const dueText = ({ nextDueDate, overdueDays }, today) => {
  if (overdueDays > 0) return `${overdueDays} gün gecikti`;
  return nextDueDate === today ? 'Bugün' : '';
};

/**
 * wa.me için ülke kodlu numara. Ülkesi belli olmayan yazım tahmin edilmez, null döner: müşterinin
 * borcu yanlış kişiye gitmesin.
 */
export const whatsappNumber = (phone) => {
  const text = String(phone ?? '').trim();
  const digits = text.replace(/\D/g, '');
  if (/^(\+|00)/.test(text)) {
    const abroad = digits.replace(/^00/, '');
    return /^[1-9]\d{7,14}$/.test(abroad) ? abroad : null;
  }
  const local = digits.replace(/^(90|0)(?=[1-9]\d{9}$)/, '');
  return /^[1-9]\d{9}$/.test(local) ? `90${local}` : null;
};

/** Hazır hatırlatma mesajıyla WhatsApp bağlantısı; mesajı kişi kendisi gönderir. Gerekmiyorsa null. */
export const reminderUrl = (plan) => {
  const number = whatsappNumber(plan.customerPhone);
  if (!number || !plan.nextDueDate) return null;
  const { customerName, nextDueDate, nextDueAmount, overdueAmount, branchName } = plan;
  const message = [
    customerName ? `Sayın ${customerName},` : 'Merhaba,',
    `${formatIsoDateTr(nextDueDate)} vadeli ${formatTRY(nextDueAmount)} tutarındaki taksitinizi hatırlatmak isteriz.`,
    overdueAmount > nextDueAmount && `Vadesi geçen taksitlerinizin toplamı ${formatTRY(overdueAmount)}.`,
    'Ödemenizi yaptıysanız bu mesajı dikkate almayınız. Teşekkür ederiz.',
    branchName,
  ];
  return `https://wa.me/${number}?text=${encodeURIComponent(message.filter(Boolean).join('\n'))}`;
};

/**
 * Düzenlenen plan satırı: { seq, dueDate, amount (yazı), paid, locked, anchor }. locked satır tamamen
 * ödenmiştir. anchor, alandaki son tam tarihtir; yıl yazılırken tarih geçici olarak bozulur.
 */
export const planRowsOf = (instalments) =>
  instalments
    .filter(({ seq }) => seq !== 0)
    .map(({ dueDate, amount, paid = 0, state }, index) => ({
      seq: index + 1,
      dueDate,
      amount: amountText(amount),
      paid,
      locked: state === 'PAID',
      anchor: dueDate,
    }));

/** Sunucuya gönderilecek satırlar. */
export const instalmentsOf = (rows) =>
  rows.map(({ dueDate, amount }) => ({ dueDate, amount: parseAmount(amount) }));

const monthsBetween = (from, to) => {
  const months = (date) => Number(date.slice(0, 4)) * 12 + Number(date.slice(5, 7));
  return months(to) - months(from);
};

const DAY_MS = 86400000;
const daysBetween = (from, to) => Math.round((Date.parse(to) - Date.parse(from)) / DAY_MS);

/** Vadeler ayın hep aynı gününde mi; o gün yoksa ayın sonu sayılır (30 Ocak, 28 Şubat, 30 Mart). */
const isMonthly = (dates) => {
  const latest = dates.reduce((found, date) => (date.slice(8) > found.slice(8) ? date : found));
  return dates.every((date) => addMonths(latest, monthsBetween(latest, date)) === date);
};

/**
 * index satırının vadesini değiştirir; shiftNext ise sonrakiler de kayar. Aydan aya giden plan aydan
 * aya kalır, düzensiz planda her vade aynı gün sayısı kadar kayar.
 */
export const moveDueDate = (rows, index, dueDate, shiftNext) => {
  const { anchor } = rows[index];
  const written = isRealDay(dueDate);
  const later = rows.slice(index + 1);
  const shifts = shiftNext && written && later.every((row) => isRealDay(row.dueDate));
  const monthly = isMonthly([anchor, ...later.map((row) => row.dueDate)]);
  const shifted = (date) =>
    monthly
      ? addMonths(dueDate, monthsBetween(anchor, date))
      : shiftIsoDate(date, daysBetween(anchor, dueDate));
  return rows.map((row, position) => {
    if (position === index) return { ...row, dueDate, anchor: written ? dueDate : anchor };
    if (position < index || !shifts) return row;
    const date = shifted(row.dueDate);
    return { ...row, dueDate: date, anchor: date };
  });
};

const dueProblem = ({ dueDate }, previous, notBefore) => {
  if (!isRealDay(dueDate)) return 'Vadeyi seçin.';
  if (notBefore && dueDate < notBefore) return `Vade ${formatIsoDateTr(notBefore)} tarihinden önce olamaz.`;
  return previous && dueDate <= previous.dueDate ? 'Vade, önceki taksitten sonra olmalı.' : '';
};

const rowAmountProblem = ({ amount, paid }) => {
  const value = parseAmount(amount);
  if (!(value > 0)) return 'Tutarı 0’dan büyük yazın.';
  return value < paid ? `Bu taksitin ${formatTRY(paid)} kadarı ödendi, daha az olamaz.` : '';
};

/**
 * Planın sorunları: { rows: [{ dueDate, amount }], sum, difference, any }. total: taksitlerin tutması
 * gereken toplam. difference toplamdan fazlası (eksikse eksi); tutarlardan biri okunamıyorsa null.
 * notBefore: ilk vadenin geçemeyeceği gün, yoksa sınır aranmaz.
 */
export const checkPlan = (rows, total, notBefore) => {
  const found = rows.map((row, index) =>
    row.locked
      ? { dueDate: '', amount: '' }
      : { dueDate: dueProblem(row, rows[index - 1], notBefore), amount: rowAmountProblem(row) }
  );
  const amounts = rows.map(({ amount }) => parseAmount(amount));
  const readable = amounts.every((amount) => amount !== null);
  const sum = readable ? sumAmounts(amounts) : null;
  const difference = readable ? sumAmounts([sum, -total]) : null;
  return {
    rows: found,
    sum,
    difference,
    any: difference !== 0 || found.some(({ dueDate, amount }) => dueDate || amount),
  };
};
