import { formatIsoDateTr } from './date';
import { itemName } from './ledgerItems';

/** Yönetici ya da en az bir mağazayı yöneten kişi. */
export const managesAny = (me) => me.admin || Object.values(me.levels).includes('MANAGE');

/** Kişinin yönettiği mağazalar. */
export const managedBranches = ({ me, setup }) =>
  setup.branches.filter(({ level }) => me.admin || level === 'MANAGE');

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

/**
 * Hareket kasadan mı geçiyor. Kart, havale ve bankadan ödenen bankadan geçer: kasa sorulmaz, kasanın gün kapanışı da
 * onları kilitlemez. Sunucudaki kuralla (LedgerEntry.usesRegister) aynıdır.
 */
export const usesRegister = (type, method) =>
  !['BANK_IN', 'BANK_OUT'].includes(type) && !['CARD', 'TRANSFER', 'BANK'].includes(method);

/** Kişinin o güne kasasız kayıt (kart, havale, hesap hareketi) girebileceği mağazalar. */
export const writableStores = ({ me, setup, date, branchId }) =>
  setup.branches.filter(({ id, active, level }) => {
    const own = me.admin ? 'MANAGE' : level;
    return (
      active &&
      (!branchId || id === branchId) &&
      (own === 'MANAGE' || (own === 'RECORD' && date === me.today))
    );
  });

const recall = (name) => {
  try {
    return localStorage.getItem(`${name}:${localStorage.getItem('auth_user') ?? ''}`);
  } catch {
    return null; // Depo kapalıysa yalnızca öneri kaybolur.
  }
};
const remember = (name, id) => {
  try {
    localStorage.setItem(`${name}:${localStorage.getItem('auth_user') ?? ''}`, id);
  } catch {
    // Kayıt yapıldı; yerinin hatırlanmaması bunu bozmamalı.
  }
};

/** Oturumdaki kişinin son satış ya da giderini girdiği kasanın id'si, metin olarak. */
export const lastRegister = () => recall('gunluk_last_register');
export const rememberRegister = (registerId) => remember('gunluk_last_register', registerId);

/** Son kasasız kaydının mağazası. */
export const lastStore = () => recall('gunluk_last_store');
export const rememberStore = (branchId) => remember('gunluk_last_store', branchId);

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

/**
 * Kasasız kaydın pencere açılırkenki mağazası: seçili gelen kasanınki, yoksa son kullanılan, o da
 * yoksa tek seçenek. Nakitten karta geçince mağaza sessizce değişmesin diye önce kasaya bakılır.
 */
export const startingStore = (stores, registerBranchId) => {
  const known = [registerBranchId, lastStore()]
    .filter(Boolean)
    .map((wanted) => stores.find(({ id }) => String(id) === String(wanted)))
    .find(Boolean);
  const start = known ?? (stores.length === 1 ? stores[0] : null);
  return start ? String(start.id) : '';
};

/** closedDay: sayfadaki günün kilitli kasaları, { date, registerIds }. Başka gün için bilgi vermez. */
export const isClosedOn = (closedDay, date, registerId) =>
  closedDay?.date === date && closedDay.registerIds.includes(registerId);

/** Yeni nakit kaydın yazılabileceği kasalar. */
export const openRegisters = ({ closedDay, date, ...rest }) =>
  writableRegisters({ date, ...rest }).filter(({ id }) => !isClosedOn(closedDay, date, id));

/** Yeni kaydın yeri bir sonraki pencerede hazır gelsin; entryWindow: useRegisterEntry sonucu. */
export const rememberPlace = ({ withRegister, form }) => {
  if (withRegister) rememberRegister(form.registerId);
  if (form.storeId) rememberStore(form.storeId);
};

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

/**
 * Kasanın ya da kasasız kaydın (storeId) ekranda ayrıca yazılması gereken mağazası; gerekmiyorsa ya
 * da görülmüyorsa null.
 */
export const storeToName = ({ setup, branchId, registerId, storeId }) => {
  if (setup.branches.length < 2) return null;
  const store = setup.branches.find(
    ({ id: ownId, registers }) => ownId === storeId || registers.some(({ id }) => id === registerId)
  );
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

  if (date !== me.today && !own.some((branch) => levelOf(branch) === 'MANAGE')) {
    return { text: 'Geçmiş güne yalnızca mağazayı yöneten kişi kayıt ekler.' };
  }

  const cashless = 'Kart, havale ve bankadan ödenen girebilirsiniz; nakit için';
  const registers = allRegisters({ me, setup }).filter(
    (register) => register.active && own.some(({ id }) => id === register.branchId)
  );
  if (!registers.length) {
    return {
      text: `${cashless} ${branchId ? 'seçtiğiniz mağazada etkin kasa' : 'etkin kasa'} yok.`,
      canSetUp: own.some((branch) => levelOf(branch) === 'MANAGE'),
    };
  }

  const allowed = registers.filter(({ level }) => level === 'MANAGE' || date === me.today);
  if (allowed.some(({ openingDate }) => openingDate <= date)) {
    const day = date === me.today ? 'Bugünün' : 'Bu günün';
    return {
      text: `${day} kasaları kapandı. ${cashless} önce günü açmak gerekir.`,
    };
  }
  const [first] = allowed.map(({ openingDate }) => openingDate).sort();
  return {
    text:
      allowed.length === 1
        ? `${cashless} kasa bu tarihte henüz açılmamıştı. Açılış tarihi: ${formatIsoDateTr(first)}.`
        : `${cashless} kasalar bu tarihte henüz açılmamıştı. İlk açılış tarihi: ${formatIsoDateTr(first)}.`,
  };
};
