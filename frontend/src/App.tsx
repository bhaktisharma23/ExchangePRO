import { lazy, Suspense, type ReactNode } from 'react';
import { Navigate, Route, Routes, useParams } from 'react-router-dom';
import { AppShell } from '@/layouts/AppShell';
import { GuestOnlyRoute, ProtectedRoute } from '@/components/auth/ProtectedRoute';
import { useSessionBootstrap } from '@/hooks/useSessionBootstrap';
import { useMarketStream } from '@/hooks/useMarketData';
import { useUserStreams } from '@/hooks/useRealtime';
import { SystemStatusPage } from '@/pages/SystemStatusPage';
import { LoginPage } from '@/pages/LoginPage';
import { RegisterPage } from '@/pages/RegisterPage';
import { AccountPage } from '@/pages/AccountPage';
import { MarketsPage } from '@/pages/MarketsPage';
import { InstrumentsPage } from '@/pages/InstrumentsPage';
import { WatchlistPage } from '@/pages/WatchlistPage';
import { PortfolioPage } from '@/pages/PortfolioPage';
import { OrdersPage } from '@/pages/OrdersPage';
import { TradesPage } from '@/pages/TradesPage';
import { SettingsPage } from '@/pages/SettingsPage';
import { LeaderboardPage } from '@/pages/LeaderboardPage';
import { AdminPage } from '@/pages/AdminPage';
import { NotFoundPage } from '@/pages/NotFoundPage';

// The chart library is large; load the trading terminal (and the chart) only when it is first opened.
const TradePage = lazy(() => import('@/pages/TradePage').then((m) => ({ default: m.TradePage })));

const pageFallback = (
  <div role="status" className="p-6 text-fg-muted">
    Loading…
  </div>
);

const protect = (page: ReactNode) => <ProtectedRoute>{page}</ProtectedRoute>;

/** Old instrument links (/instruments/:symbol) open the trading terminal. */
function InstrumentRedirect() {
  const { symbol = '' } = useParams();
  return <Navigate to={`/trade/${encodeURIComponent(symbol)}`} replace />;
}

export function App() {
  useSessionBootstrap();
  useMarketStream();
  useUserStreams();

  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/markets" replace />} />
        <Route path="markets" element={protect(<MarketsPage />)} />
        <Route path="trade" element={<Navigate to="/trade/RELIANCE" replace />} />
        <Route path="trade/:symbol" element={protect(<Suspense fallback={pageFallback}><TradePage /></Suspense>)} />
        <Route path="instruments" element={protect(<InstrumentsPage />)} />
        <Route path="instruments/:symbol" element={<InstrumentRedirect />} />
        <Route path="watchlist" element={protect(<WatchlistPage />)} />
        <Route path="portfolio" element={protect(<PortfolioPage />)} />
        <Route path="orders" element={protect(<OrdersPage />)} />
        <Route path="trades" element={protect(<TradesPage />)} />
        <Route path="leaderboard" element={protect(<LeaderboardPage />)} />
        <Route path="admin" element={<ProtectedRoute requiredRole="ADMIN"><AdminPage /></ProtectedRoute>} />
        <Route path="account" element={protect(<AccountPage />)} />
        <Route path="settings" element={protect(<SettingsPage />)} />
        <Route path="login" element={<GuestOnlyRoute><LoginPage /></GuestOnlyRoute>} />
        <Route path="register" element={<GuestOnlyRoute><RegisterPage /></GuestOnlyRoute>} />
        <Route path="system" element={<SystemStatusPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
