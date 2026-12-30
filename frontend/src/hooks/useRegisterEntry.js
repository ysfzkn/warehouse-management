import { useState } from 'react';
import { formatIsoDateTr } from '../utils/date';
import { amountProblem, amountText, parseAmount } from '../utils/ledgerAmount';
import { isMissing, ledgerApi } from '../utils/ledgerApi';
import { allRegisters, isClosedOn, startingRegister, writableRegisters } from '../utils/ledgerRegisters';
import { useEntryWindow } from './useEntryWindow';
import { useLedgerSetup } from './useLedgerSetup';

/** Seçim kutuları metinle çalışır, istek sayı ister; boş seçim null gönderilir. */
export const idText = (id) => (id === null || id === undefined ? '' : String(id));
export const idValue = (text) => (text ? Number(text) : null);

/** Devreden taksit hiçbir günde görünmez, planından okunur. */
const loadPlanEntry = async (planId) => {
  try {
    return (await ledgerApi.plan(planId)).entry;
  } catch (err) {
    if (isMissing(err)) return null;
    throw err;
  }
};

/** Tek kaydı okuyan uç yok. Gün yanıtı sayfasızdır, kayıt kendi gününde aranır. */
const loadEntryOf = async ({ type, date }, entryId) => {
  if (type === 'OPENING_INSTALMENT') return loadPlanEntry(entryId);
  const { income, expenses, transfers, collections = [] } = await ledgerApi.day({ date });
  return [...income, ...expenses, ...transfers, ...collections].find(({ id }) => id === entryId) ?? null;
};

const dateProblem = (date, today, registers) => {
  if (!date || date > today) return 'Bugünü ya da geçmiş bir günü seçin.';
  const notOpened = registers.find(({ openingDate }) => openingDate > date);
  return notOpened
    ? `Kasa ${formatIsoDateTr(notOpened.openingDate)} tarihinde açıldı. O günü ya da sonrasını seçin.`
    : '';
};

/**
 * Kasaya bağlı hareketlerin penceresi (EntryModal, CashMoveModal): useEntryWindow'a tutar, kasa,
 * tarih ve açıklamayı ekler. Yeni kayıt date ile açılır; kayıtlı hareket hep kendi tarihini taşır.
 *
 * - registerId: kişinin satırından geldiği kasa (startingRegister)
 * - closedDay: sayfadaki günün kilitli kasaları (isClosedOn); o günde seçilemezler
 * - extraForm, formOf(entry), read(form): pencerenin kendi alanları; read { body, problems } döndürür
 * - kalanı useEntryWindow'a geçer
 */
export function useRegisterEntry({
  type,
  entry,
  date,
  branchId,
  registerId,
  closedDay,
  extraForm,
  formOf,
  read,
  ...rest
}) {
  const { me, setup } = useLedgerSetup();
  const [initialForm] = useState(() => {
    const open = writableRegisters({ me, setup, date, branchId }).filter(
      ({ id }) => !isClosedOn(closedDay, date, id)
    );
    return {
      amount: '',
      date,
      registerId: startingRegister(open, registerId),
      description: '',
      ...extraForm,
    };
  });
  const closedProblem = (day, id) =>
    isClosedOn(closedDay, day, id) ? 'Bu kasanın günü kapalı. Başka bir kasa ya da gün seçin.' : '';

  const entryWindow = useEntryWindow({
    ...rest,
    entry,
    initialForm,
    formOf: (saved) => ({
      amount: amountText(saved.amount),
      date: saved.date,
      registerId: idText(saved.registerId),
      description: saved.description ?? '',
      ...formOf(saved),
    }),
    read: (form) => {
      const own = read(form);
      const amount = parseAmount(form.amount);
      const body = {
        type,
        amount,
        date: form.date,
        registerId: idValue(form.registerId),
        description: form.description.trim() || null,
        ...own.body,
      };
      const chosen = allRegisters({ me, setup }).filter(({ id }) =>
        [body.registerId, body.counterRegisterId].includes(id)
      );
      return {
        body,
        problems: {
          amount: amountProblem(amount),
          registerId: form.registerId ? closedProblem(form.date, body.registerId) : 'Kasayı seçin.',
          date: dateProblem(form.date, me.today, chosen),
          ...own.problems,
          counterRegisterId:
            own.problems.counterRegisterId || closedProblem(form.date, body.counterRegisterId),
        },
      };
    },
    loadEntry: (id) => loadEntryOf(entryWindow.current, id),
  });
  return { ...entryWindow, closedDay };
}
