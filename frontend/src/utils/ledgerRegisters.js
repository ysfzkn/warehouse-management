import { formatIsoDateTr } from './date';
import { itemName } from './ledgerItems';

/** Yönetici ya da en az bir mağazayı yöneten kişi. */
export const managesAny = (me) => me.admin || Object.values(me.levels).includes('MANAGE');

/** Görülen bütün kasalar: { id, branchId, label, openingDate, active, level }. */
export const allRegisters = ({ me, setup }) =>
  setup.branches.flatMap((branch) =>
    branch.registers.map(({ id, name, openingDate, active: registerActive }) => {
      const active = branch.active && registerActive;
      return {
        id,
        branchId: branch.id,
        label: itemName({ name: `${branch.name}, ${name}`, active }),
        openingDate,
        active,
        level: me.admin ? 'MANAGE' : branch.level,
      };
    })
  );

/** Kişinin o güne kayıt girebileceği kasalar; geçmiş gün "Yönetir" ister. branchId yoksa hepsi. */
export const writableRegisters = ({ me, setup, date, branchId }) =>
  allRegisters({ me, setup }).filter(
    (register) =>
      register.active &&
      (!branchId || register.branchId === branchId) &&
      register.openingDate <= date &&
      (register.level === 'MANAGE' || (register.level === 'RECORD' && date === me.today))
  );

const storageKey = () => `gunluk_last_register:${localStorage.getItem('auth_user') ?? ''}`;

/** Oturumdaki kişinin son satış ya da giderini girdiği kasanın id'si, metin olarak. */
export const lastRegister = () => {
  try {
    return localStorage.getItem(storageKey());
  } catch {
    return null; // Depo kapalıysa yalnızca öneri kaybolur.
  }
};

export const rememberRegister = (registerId) => {
  try {
    localStorage.setItem(storageKey(), registerId);
  } catch {
    // Kayıt yapıldı; kasanın hatırlanmaması bunu bozmamalı.
  }
};

/**
 * Pencerenin açılıştaki kasası. Kişi bir kasanın satırından geldiyse (requested) yalnızca o kasa
 * seçilir; seçilemiyorsa boş kalır, yerine sessizce başkası geçmez. Değilse son kullanılan, o da
 * yoksa tek seçenek.
 */
export const startingRegister = (registers, requested) => {
  const wanted = String(requested ?? lastRegister());
  const known = registers.find(({ id }) => String(id) === wanted);
  const only = !requested && registers.length === 1 ? registers[0] : null;
  const start = known ?? only;
  return start ? String(start.id) : '';
};

/** closedDay: sayfadaki günün kilitli kasaları, { date, registerIds }. Başka gün için bilgi vermez. */
export const isClosedOn = (closedDay, date, registerId) =>
  closedDay?.date === date && closedDay.registerIds.includes(registerId);

/**
 * Kaydın kasa adları: { register, counterRegister }. Kasa adı yalnızca kendi mağazasında tektir;
 * ekranda tek mağaza (branchId) yoksa ya da kasa başka mağazadaysa adının önüne mağazası yazılır.
 */
export const registerNames = (entry, { setup, branchId }) => {
  const nameOf = (registerId, name) => {
    const store = storeToName({ setup, branchId, registerId });
    return store ? `${store}, ${name}` : name;
  };
  return {
    register: nameOf(entry.registerId, entry.registerName),
    counterRegister: nameOf(entry.counterRegisterId, entry.counterRegisterName),
  };
};

/** Kasanın, ekranda ayrıca yazılması gereken mağazası; gerekmiyorsa ya da görülmüyorsa null. */
export const storeToName = ({ setup, branchId, registerId }) => {
  if (setup.branches.length < 2) return null;
  const store = setup.branches.find(({ registers }) => registers.some(({ id }) => id === registerId));
  return store && store.id !== branchId ? store.name : null;
};

const records = (level) => level === 'RECORD' || level === 'MANAGE';

/**
 * Seçili gün ve mağazada açık kasa yokken kayıt eklenememesinin sebebi: { text, canSetUp }.
 * canSetUp, kişinin kasayı kendisinin ekleyebileceğini söyler. Yalnızca gören kişi için null.
 */
export const whyCannotAdd = ({ me, setup, date, branchId }) => {
  const levelOf = (branch) => (me.admin ? 'MANAGE' : branch.level);
  const own = setup.branches.filter(
    (branch) => (!branchId || branch.id === branchId) && records(levelOf(branch))
  );
  if (!own.length) return null;
  if (branchId && !own[0].active) return { text: 'Seçtiğiniz mağaza pasif, yeni kayıt girilemez.' };

  const registers = allRegisters({ me, setup }).filter(
    (register) => register.active && own.some(({ id }) => id === register.branchId)
  );
  if (!registers.length) {
    return {
      text: branchId ? 'Seçtiğiniz mağazada etkin kasa yok.' : 'Etkin kasa yok.',
      canSetUp: own.some((branch) => levelOf(branch) === 'MANAGE'),
    };
  }

  const allowed = registers.filter(({ level }) => level === 'MANAGE' || date === me.today);
  if (!allowed.length) return { text: 'Geçmiş güne yalnızca mağazayı yöneten kişi kayıt ekler.' };
  if (allowed.some(({ openingDate }) => openingDate <= date)) {
    const day = date === me.today ? 'Bugünün' : 'Bu günün';
    return { text: `${day} kasaları kapandı. Kayıt eklemek için önce günü açmak gerekir.` };
  }
  const [first] = allowed.map(({ openingDate }) => openingDate).sort();
  return {
    text:
      allowed.length === 1
        ? `Kasa bu tarihte henüz açılmamıştı. Açılış tarihi: ${formatIsoDateTr(first)}.`
        : `Kayıt girebileceğiniz kasalar bu tarihte henüz açılmamıştı. İlk açılış tarihi: ${formatIsoDateTr(first)}.`,
  };
};
