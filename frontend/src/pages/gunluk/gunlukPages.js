import { lazy } from 'react';

const SetupPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './SetupPage'));

/** Yöneticiye ve en az bir mağazayı yönetene açık. */
const managesAny = (me) => me.admin || Object.values(me.levels).includes('MANAGE');

/**
 * Günlük ekranları, alt menüdeki sırayla. Page alanı olmayan ekran ne menüde görünür ne açılır.
 * allowed yalnızca çalışmayacak ekranı gizler; yetkiyi sunucu denetler.
 */
export const GUNLUK_PAGES = [
  { path: '/gunluk', label: 'Bugün' },
  { path: '/gunluk/bankalar', label: 'Banka takibi' },
  { path: '/gunluk/giderler', label: 'Giderler' },
  { path: '/gunluk/hareketler', label: 'Tüm hareketler' },
  { path: '/gunluk/magazalar', label: 'Mağazalar ve yetkiler', allowed: managesAny, Page: SetupPage },
];
