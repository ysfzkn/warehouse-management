import { lazy } from 'react';
import { managesAny } from '../../utils/ledgerRegisters';

const BankPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './BankPage'));
const DayPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './DayPage'));
const EntriesPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './EntriesPage'));
const ExpensesPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './ExpensesPage'));
const SetupPage = lazy(() => import(/* webpackChunkName: "admin-gunluk" */ './SetupPage'));

/**
 * Günlük ekranları, alt menüdeki sırayla. Page alanı olmayan ekran ne menüde görünür ne açılır.
 * allowed yalnızca çalışmayacak ekranı gizler; yetkiyi sunucu denetler.
 */
export const GUNLUK_PAGES = [
  { path: '/gunluk', label: 'Bugün', Page: DayPage },
  { path: '/gunluk/bankalar', label: 'Banka takibi', Page: BankPage },
  { path: '/gunluk/giderler', label: 'Giderler', Page: ExpensesPage },
  { path: '/gunluk/hareketler', label: 'Tüm hareketler', Page: EntriesPage },
  { path: '/gunluk/magazalar', label: 'Mağazalar ve yetkiler', allowed: managesAny, Page: SetupPage },
];
