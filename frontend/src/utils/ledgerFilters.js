import { isRealDay } from './date';
import { TYPE_NAMES } from './ledgerEntryTexts';
import { SALE_METHODS } from './ledgerMethods';

/**
 * Hareket süzgeçleri ile adres çubuğu arasındaki çeviri. Süzgeç nesnesi GET /entries adlarını
 * kullanır ve yalnızca etkin olanları taşır: { type: 'SALE', branchId: 1 }. Adres elle yazılmış ya
 * da eskimiş olabilir; anlaşılmayan ya da kişinin görmediği değer hata vermeden düşer.
 */

export const SEARCH_LIMIT = 100;

/** Mağazası olmayan, yalnızca yöneticinin gördüğü türler. */
const ADMIN_TYPES = ['OPENING_RECEIVABLE', 'BANK_TRANSFER'];

/** Kişinin süzebileceği türler. */
export const typesFor = (me) =>
  Object.keys(TYPE_NAMES).filter((type) => me.admin || !ADMIN_TYPES.includes(type));

const idIn = (items, text) =>
  /^\d+$/.test(text) ? items.find(({ id }) => id === Number(text))?.id : undefined;
const oneOf = (values, text) => (values.includes(text) ? text : undefined);
const day = (text) => (isRealDay(text) ? text : undefined);

export const readFilters = (params, { me, setup }) => {
  const read = (name) => params.get(name) ?? '';
  const branchId = idIn(setup.branches, read('branchId'));
  const registers = setup.branches
    .filter(({ id }) => !branchId || id === branchId)
    .flatMap((branch) => branch.registers);
  const filters = {
    from: day(read('from')),
    to: day(read('to')),
    branchId,
    registerId: idIn(registers, read('registerId')),
    type: oneOf(typesFor(me), read('type')),
    method: oneOf(Object.keys(SALE_METHODS), read('method')),
    bankId: idIn(setup.banks, read('bankId')),
    categoryId: idIn(setup.categories, read('categoryId')),
    createdBy: read('createdBy'),
    q: read('q').trim().slice(0, SEARCH_LIMIT),
    unchecked: read('unchecked') === 'true',
    includeCancelled: read('includeCancelled') === 'true',
  };
  return Object.fromEntries(Object.entries(filters).filter(([, value]) => value));
};

export const writeFilters = (filters) =>
  new URLSearchParams(
    Object.entries(filters)
      .filter(([, value]) => value)
      .map(([name, value]) => [name, String(value)])
  );
