import { useState } from 'react';
import { formatIsoDateTr } from '../utils/date';
import { amountProblem, amountText, parseAmount } from '../utils/ledgerAmount';
import { isMissing, ledgerApi } from '../utils/ledgerApi';
import {
  allRegisters,
  isClosedOn,
  openRegisters,
  startingRegister,
  startingStore,
  usesRegister,
  writableStores,
} from '../utils/ledgerRegisters';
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
 * Kasaya ya da mağazaya bağlı hareketlerin penceresi (EntryModal, CashMoveModal): useEntryWindow'a
 * tutar, yer, tarih ve açıklamayı ekler. Para kasadan geçiyorsa yer kasadır, bankadan geçiyorsa
 * yalnızca mağaza (usesRegister). Yeni kayıt date ile açılır; kayıtlı hareket kendi tarihini taşır.
 *
 * - registerId: kişinin satırından geldiği kasa (startingRegister)
 * - closedDay: sayfadaki günün kilitli kasaları (isClosedOn); o günde seçilemezler. Var olan kaydı
 *   düzelten yönetici seçebilir, gün sonu farkını sunucu yeniden hesaplar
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
    const open = openRegisters({ me, setup, date, branchId, closedDay });
    const start = startingRegister(open, registerId);
    return {
      amount: '',
      date,
      registerId: start,
      storeId: startingStore(
        writableStores({ me, setup, date, branchId }),
        open.find(({ id }) => String(id) === start)?.branchId
      ),
      description: '',
      ...extraForm,
    };
  });
  const registers = allRegisters({ me, setup });
  const reopens = (id) => !!entry && registers.find((register) => register.id === id)?.level === 'MANAGE';
  const isClosed = (day, id) => isClosedOn(closedDay, day, id) && !reopens(id);
  const closedProblem = (day, id) =>
    isClosed(day, id) ? 'Bu kasanın günü kapalı. Başka bir kasa ya da gün seçin.' : '';
  const chosenIn = (body) =>
    registers.filter(({ id }) => [body.registerId, body.counterRegisterId].includes(id));
  /** Kaydın kasası yoksa, ödeme nakde çevrilirse önerilecek kasa. */
  const onlyRegisterOf = (storeId) => {
    const own = registers.filter((register) => register.active && register.branchId === storeId);
    return own.length === 1 ? own[0].id : null;
  };

  const entryWindow = useEntryWindow({
    ...rest,
    entry,
    initialForm,
    formOf: (saved) => ({
      amount: amountText(saved.amount),
      date: saved.date,
      registerId: idText(saved.registerId ?? onlyRegisterOf(saved.branchId)),
      storeId: idText(saved.branchId),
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
        description: form.description.trim() || null,
        ...own.body,
      };
      const withRegister = usesRegister(type, body.method);
      if (withRegister) body.registerId = idValue(form.registerId);
      else body.branchId = idValue(form.storeId);
      return {
        body,
        problems: {
          amount: amountProblem(amount),
          registerId:
            withRegister && !form.registerId ? 'Kasayı seçin.' : closedProblem(form.date, body.registerId),
          storeId: withRegister || form.storeId ? '' : 'Mağazayı seçin.',
          date: dateProblem(form.date, me.today, chosenIn(body)),
          ...own.problems,
          counterRegisterId:
            own.problems.counterRegisterId || closedProblem(form.date, body.counterRegisterId),
        },
      };
    },
    loadEntry: (id) => loadEntryOf(entryWindow.current, id),
  });

  const { form, current, body } = entryWindow;
  const places = body.branchId ? setup.branches.filter(({ id }) => id === body.branchId) : chosenIn(body);
  return {
    ...entryWindow,
    isClosed,
    withRegister: usesRegister(type, body.method),
    /** Seçilen yeri yönetiyor mu; geçmiş güne yalnızca yöneten yazar. */
    manages: me.admin || (places.length > 0 && places.every(({ level }) => level === 'MANAGE')),
    /** Kaydedilirse kapalı bir günün nakdi değişir. */
    changesClosedDay:
      !!current?.editable &&
      body.method !== 'INSTALMENT' &&
      type !== 'OPENING_INSTALMENT' &&
      (current.dayClosed || chosenIn(body).some(({ id }) => isClosedOn(closedDay, form.date, id))),
  };
}
