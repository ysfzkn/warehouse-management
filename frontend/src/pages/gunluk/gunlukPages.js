import { lazy } from 'react';
import { managesAny } from '../../utils/ledgerRegisters';

const DayPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './DayPage'));
const SetupPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './SetupPage'));

/**
 * Günlük ekranları, alt menüdeki sırayla. Page alanı olmayan ekran ne menüde görünür ne açılır.
 * allowed yalnızca çalışmayacak ekranı gizler; yetkiyi sunucu denetler.
 */
export const GUNLUK_PAGES = [
  { path: '/gunluk', label: 'Bugün', Page: DayPage },
  { path: '/gunluk/bankalar', label: 'Banka takibi' },
  { path: '/gunluk/giderler', label: 'Giderler' },
  { path: '/gunluk/hareketler', label: 'Tüm hareketler' },
  { path: '/gunluk/magazalar', label: 'Mağazalar ve yetkiler', allowed: managesAny, Page: SetupPage },
];
