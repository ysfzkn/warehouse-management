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
  { path: '/gunluk', label: 'Bugün', icon: 'fa-calendar-day', Page: DayPage },
  { path: '/gunluk/bankalar', label: 'Banka takibi', icon: 'fa-university', Page: BankPage },
  { path: '/gunluk/giderler', label: 'Giderler', icon: 'fa-receipt', Page: ExpensesPage },
  { path: '/gunluk/hareketler', label: 'Tüm hareketler', icon: 'fa-list', Page: EntriesPage },
  {
    path: '/gunluk/magazalar',
    label: 'Mağazalar ve yetkiler',
    icon: 'fa-store',
    allowed: managesAny,
    Page: SetupPage,
  },
];
