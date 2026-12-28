import React, { createContext, useContext, useState, useCallback, useEffect, useMemo, useRef } from 'react';
import { onAuthChange } from '../utils/authEvents';
import { ledgerApi } from '../utils/ledgerApi';

/**
 * Admin workspace ("çalışma alanı") split: WMS (warehouse ops), ECOM (e-commerce) and
 * GUNLUK (branch income and expense ledger).
 * A single top-bar toggle switches the whole admin experience — menu set and the
 * notification feed — so an operator focuses on one domain at a time. The choice
 * persists in localStorage. `available` lists the workspaces the user may open: stock roles
 * have WMS, plus GUNLUK when they hold a branch grant; FINANCE has only GUNLUK.
 */
const WorkspaceContext = createContext({
  workspace: 'WMS',
  setWorkspace: () => {},
  isWms: true,
  isEcom: false,
  isGunluk: false,
  canLedger: false,
  available: ['WMS'],
  reportLedgerAccess: () => {},
});

const STORAGE_KEY = 'admin_workspace';
const WORKSPACES = ['WMS', 'ECOM', 'GUNLUK'];

/** Which workspace a given admin path belongs to. null = shared (don't auto-switch). */
const ECOM_PREFIXES = [
  '/admin/sales-dashboard',
  '/admin/orders',
  '/admin/returns',
  '/admin/payments',
  '/admin/invoices',
  '/admin/customers',
  '/admin/support-tickets',
  '/admin/contact-messages',
  '/admin/coupons',
  '/admin/reviews',
];
const WMS_PREFIXES = ['/warehouses', '/drivers', '/stock', '/stock-imports', '/admin/stock-movements'];

export function domainForPath(pathname) {
  if (!pathname) return null;
  if (pathname === '/') return 'WMS';
  if (pathname.startsWith('/gunluk')) return 'GUNLUK';
  if (ECOM_PREFIXES.some((p) => pathname.startsWith(p))) return 'ECOM';
  if (WMS_PREFIXES.some((p) => pathname.startsWith(p))) return 'WMS';
  return null; // shared pages (settings, assistant, help, catalog) — keep current workspace
}

const readRole = () => {
  try {
    return localStorage.getItem('auth_role') || 'ADMIN';
  } catch {
    return 'ADMIN';
  }
};

const readSavedWorkspace = () => {
  try {
    return localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
};

const saveWorkspace = (ws) => {
  try {
    localStorage.setItem(STORAGE_KEY, ws);
  } catch {
    /* ignore */
  }
};

const isStockRole = (role) => role === 'STOCK_IN' || role === 'STOCK_OUT';

const workspacesFor = (role, canLedger) => {
  if (role === 'ADMIN') return WORKSPACES;
  if (role === 'FINANCE') return ['GUNLUK'];
  return canLedger ? ['WMS', 'GUNLUK'] : ['WMS'];
};

const NO_GRANT = { allowed: false, loading: false, failed: false };

/**
 * Whether a stock user holds a Günlük grant. Only the server knows, so it is asked again on every
 * auth change: two users with the same role can follow each other in one tab. A failed answer
 * counts as "no grant" and leaves the warehouse panel untouched, until the window regains focus or
 * the Günlük screens report an answer of their own.
 */
function useStockLedgerGrant() {
  const [grant, setGrant] = useState({ ...NO_GRANT, loading: true });
  const session = useRef(0);

  const ask = useCallback(async () => {
    session.current += 1;
    const asked = session.current;
    const needed = isStockRole(readRole()) && !!localStorage.getItem('auth_token');
    setGrant({ ...NO_GRANT, loading: needed });
    if (!needed) return;
    let answer;
    try {
      answer = { ...NO_GRANT, allowed: (await ledgerApi.me()).hasAccess === true };
    } catch {
      answer = { ...NO_GRANT, failed: true };
    }
    if (asked === session.current) setGrant(answer);
  }, []);

  /** An answer the Günlük screens got for the signed-in user; newer than any question still open. */
  const report = useCallback((allowed) => {
    if (!isStockRole(readRole())) return;
    session.current += 1;
    setGrant({ ...NO_GRANT, allowed });
  }, []);

  const { failed } = grant;
  useEffect(() => {
    if (!failed) return undefined;
    window.addEventListener('focus', ask);
    return () => window.removeEventListener('focus', ask);
  }, [failed, ask]);

  return { ...grant, ask, report };
}

export function WorkspaceProvider({ children }) {
  const [role, setRole] = useState(readRole);
  const [chosen, setChosen] = useState(readSavedWorkspace);
  const { allowed, loading, ask, report } = useStockLedgerGrant();

  // Keep role and grant in sync with auth changes (login/logout).
  useEffect(() => {
    const onAuth = () => {
      setRole(readRole());
      ask();
    };
    onAuth();
    return onAuthChange(onAuth);
  }, [ask]);

  const canLedger = role === 'ADMIN' || role === 'FINANCE' || allowed;
  const available = useMemo(() => workspacesFor(role, canLedger), [role, canLedger]);
  // While the grant is being asked, a refresh inside Günlük keeps its workspace.
  const selectable = workspacesFor(role, canLedger || (isStockRole(role) && loading));
  const workspace = selectable.includes(chosen) ? chosen : selectable[0];

  // Once Günlük turns out to be closed, forget it as the saved choice too; otherwise the next time
  // the grant is asked the top bar would jump to Günlük on a warehouse page.
  const refused = isStockRole(role) && !allowed && !loading && chosen === 'GUNLUK';
  useEffect(() => {
    if (!refused) return;
    setChosen('WMS');
    saveWorkspace('WMS');
  }, [refused]);

  const setWorkspace = useCallback((ws) => {
    if (!WORKSPACES.includes(ws)) return;
    setChosen(ws);
    saveWorkspace(ws);
    try {
      window.dispatchEvent(new CustomEvent('workspace-changed', { detail: ws }));
    } catch {
      /* ignore */
    }
  }, []);

  return (
    <WorkspaceContext.Provider
      value={{
        workspace,
        setWorkspace,
        isWms: workspace === 'WMS',
        isEcom: workspace === 'ECOM',
        isGunluk: workspace === 'GUNLUK',
        canLedger,
        available,
        reportLedgerAccess: report,
      }}
    >
      {children}
    </WorkspaceContext.Provider>
  );
}

export function useWorkspace() {
  return useContext(WorkspaceContext);
}
