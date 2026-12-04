import { useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { Activity, LogOut, Menu, Settings, X } from 'lucide-react';
import { MarketDataBadge } from '@/components/MarketDataBadge';
import { InstrumentSearch } from '@/components/market/InstrumentSearch';
import { NotificationsBell } from '@/components/trading/NotificationsBell';
import { Toaster } from '@/components/ui/Toaster';
import { AssistantChat } from '@/components/assistant/AssistantChat';
import { useSystemStatus } from '@/hooks/useSystemStatus';
import { useLogout } from '@/hooks/useAuthActions';
import { useMyAccount } from '@/hooks/useAccount';
import { useAuthStore } from '@/stores/authStore';
import { formatInr } from '@/utils/format';

const NAV = [
  { to: '/markets', label: 'Markets' },
  { to: '/trade/RELIANCE', match: '/trade', label: 'Trade' },
  { to: '/instruments', label: 'Instruments' },
  { to: '/watchlist', label: 'Watchlist' },
  { to: '/portfolio', label: 'Portfolio', trader: true },
  { to: '/orders', label: 'Orders', trader: true },
  { to: '/trades', label: 'Trades', trader: true },
  { to: '/leaderboard', label: 'Leaderboard' },
  { to: '/admin', label: 'Admin', admin: true },
];

/** Application frame: navigation, search, balance, notifications and session controls; routed content; footer. */
export function AppShell() {
  const { data } = useSystemStatus();
  const status = useAuthStore((s) => s.status);
  const signedIn = status === 'authenticated';
  const location = useLocation();
  // The mobile menu belongs to the page it was opened on, so navigating closes it.
  const [menuPath, setMenuPath] = useState<string | null>(null);
  const menuOpen = menuPath === location.pathname;

  return (
    <div className="flex min-h-full flex-col">
      <header className="relative flex h-11 shrink-0 items-center gap-3 border-b border-line bg-surface px-3">
        {signedIn && (
          <button
            type="button"
            aria-label={menuOpen ? 'Close menu' : 'Open menu'}
            aria-expanded={menuOpen}
            onClick={() => setMenuPath(menuOpen ? null : location.pathname)}
            className="rounded-sm p-1 text-fg-muted hover:text-fg lg:hidden"
          >
            {menuOpen ? <X className="h-4 w-4" aria-hidden /> : <Menu className="h-4 w-4" aria-hidden />}
          </button>
        )}
        <Link to="/" className="flex shrink-0 items-center gap-2">
          <Activity className="h-4 w-4 text-accent" aria-hidden />
          <span className="text-sm font-bold tracking-[0.18em]">EXCHANGE PRO</span>
        </Link>
        {signedIn && (
          <nav aria-label="Main" className="hidden items-center gap-0.5 lg:flex">
            <NavItems />
          </nav>
        )}
        <div className="ml-auto flex items-center gap-2">
          {signedIn && (
            <div className="hidden md:block">
              <InstrumentSearch />
            </div>
          )}
          <div className="hidden xl:block">
            <MarketDataBadge marketData={data?.marketData} />
          </div>
          {signedIn && <HeaderBalance />}
          {signedIn && <TraderBell />}
          <SessionControls />
        </div>
        {signedIn && menuOpen && (
          <nav aria-label="Main" className="absolute inset-x-0 top-11 z-40 flex flex-col gap-0.5 border-b border-line bg-surface p-2 lg:hidden">
            <div className="mb-2 md:hidden">
              <InstrumentSearch />
            </div>
            <NavItems />
          </nav>
        )}
      </header>

      <main className="flex-1 p-3 md:p-4">
        <Outlet />
      </main>

      <footer className="flex flex-wrap justify-between gap-2 border-t border-line px-4 py-2 text-[11px] text-fg-muted">
        <span>Trading simulator. All funds are virtual; prices are SIMULATED DATA; no real securities are bought or sold.</span>
        <NavLink to="/system" className="hover:text-fg">System status</NavLink>
      </footer>
      <Toaster />
      {signedIn && <AssistantChat />}
    </div>
  );
}

function NavItems() {
  const isTrader = useAuthStore((s) => s.user?.role === 'USER');
  const isAdmin = useAuthStore((s) => s.user?.role === 'ADMIN');
  const { pathname } = useLocation();
  return (
    <>
      {NAV.filter((n) => (!n.trader || isTrader) && (!n.admin || isAdmin)).map((n) => {
        const active = pathname === n.to || pathname.startsWith(`${n.match ?? n.to}/`) || (n.match !== undefined && pathname.startsWith(n.match));
        return (
          <Link
            key={n.label}
            to={n.to}
            aria-current={active ? 'page' : undefined}
            className={`rounded-sm px-2.5 py-1 ${active ? 'bg-surface-3 text-fg' : 'text-fg-muted hover:text-fg'}`}
          >
            {n.label}
          </Link>
        );
      })}
    </>
  );
}

function HeaderBalance() {
  const account = useMyAccount();
  if (!account.data) return null;
  return (
    <Link to="/account" title="Available virtual cash" className="hidden rounded-sm border border-line px-2 py-0.5 sm:block hover:border-accent/50">
      <span className="text-[10px] uppercase tracking-wider text-fg-muted">Cash </span>
      <span className="num font-mono font-semibold">{formatInr(account.data.availableBalance)}</span>
    </Link>
  );
}

function TraderBell() {
  const isTrader = useAuthStore((s) => s.user?.role === 'USER');
  return isTrader ? <NotificationsBell /> : null;
}

function SessionControls() {
  const status = useAuthStore((s) => s.status);
  const user = useAuthStore((s) => s.user);
  const logout = useLogout();
  const navigate = useNavigate();

  if (status === 'initializing') return null;
  if (status === 'anonymous' || !user) {
    return (
      <div className="flex items-center gap-2">
        <Link to="/login" className="px-2 text-fg-muted hover:text-fg">
          Sign in
        </Link>
        <Link to="/register" className="rounded-sm bg-accent px-2.5 py-1 font-semibold text-white hover:bg-accent/90">
          Register
        </Link>
      </div>
    );
  }
  return (
    <div className="flex items-center gap-1">
      <Link to="/settings" className="hidden items-center gap-1.5 rounded-sm px-2 py-1 text-fg-muted hover:bg-surface-3 hover:text-fg sm:inline-flex" title="Profile and settings">
        <Settings className="h-3.5 w-3.5" aria-hidden />
        <span className="max-w-[120px] truncate text-fg">{user.displayName}</span>
        {user.role === 'ADMIN' && (
          <span className="rounded-sm border border-accent/40 px-1.5 py-0.5 text-[10px] font-bold text-accent">ADMIN</span>
        )}
      </Link>
      <button
        type="button"
        onClick={() => logout.mutate(undefined, { onSettled: () => navigate('/login', { replace: true }) })}
        disabled={logout.isPending}
        aria-label="Sign out"
        className="inline-flex items-center gap-1 rounded-sm px-2 py-1 text-fg-muted hover:bg-surface-3 hover:text-fg disabled:opacity-50"
      >
        <LogOut className="h-3.5 w-3.5" aria-hidden />
        <span className="hidden sm:inline">Sign out</span>
      </button>
    </div>
  );
}
