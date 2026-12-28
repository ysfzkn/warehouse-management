import React, { Suspense } from 'react';
import { Navigate, NavLink, useLocation } from 'react-router-dom';
import EmptyState from '../../components/EmptyState';
import ErrorState from '../../components/ErrorState';
import LedgerLoading from '../../components/gunluk/LedgerLoading';
import { LedgerSetupProvider, useLedgerSetup } from '../../hooks/useLedgerSetup';
import { GUNLUK_PAGES } from './gunlukPages';
import './gunluk.css';

function GunlukScreens({ pages }) {
  const { me, loading, error, reload } = useLedgerSetup();
  const path = useLocation().pathname.replace(/\/+$/, '');

  if (loading) return <LedgerLoading />;
  if (error) return <ErrorState title="Günlük açılamadı" description={error} onRetry={reload} />;
  if (!me.admin && !me.hasAccess) {
    return (
      <EmptyState
        icon="fas fa-lock"
        title="Mağaza yetkiniz yok"
        description="Size henüz bir mağaza yetkisi verilmemiş. Yöneticinizden isteyin."
      />
    );
  }

  const open = pages.filter(({ Page, allowed }) => Page && (!allowed || allowed(me)));
  const current = open.find((page) => page.path === path);
  return (
    <>
      <nav className="gunluk-nav" aria-label="Günlük menüsü">
        {open.map(({ path: to, label }) => (
          <NavLink key={to} to={to} end>
            {label}
          </NavLink>
        ))}
      </nav>
      {current && (
        <Suspense fallback={<LedgerLoading />}>
          <current.Page />
        </Suspense>
      )}
      {!current && open.length > 0 && <Navigate to={open[0].path} replace />}
    </>
  );
}

/** Günlük ekranlarının ortak çerçevesi: alt menü, yetki durumu ve useLedgerSetup verisi. */
export default function GunlukLayout({ pages = GUNLUK_PAGES }) {
  return (
    <LedgerSetupProvider>
      <div className="gunluk">
        <GunlukScreens pages={pages} />
      </div>
    </LedgerSetupProvider>
  );
}
