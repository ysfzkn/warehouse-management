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

/** Pencerenin açılıştaki kasası: listedeyse tercih edilen, tek seçenekse o, değilse boş. */
export const startingRegister = (registers, preferred) => {
  const known = registers.find(({ id }) => String(id) === String(preferred));
  const start = known ?? (registers.length === 1 ? registers[0] : null);
  return start ? String(start.id) : '';
};
