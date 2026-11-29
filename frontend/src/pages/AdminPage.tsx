import { useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router-dom';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Panel } from '@/components/ui/Panel';
import { Pager } from '@/components/ui/Pager';
import { Segmented } from '@/components/ui/Segmented';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { SideLabel } from '@/components/trading/OrderStatusBadge';
import { adminApi, type AdminInstrument } from '@/services/adminApi';
import { useAuthStore } from '@/stores/authStore';
import { toast } from '@/stores/toastStore';
import { describeError } from '@/utils/apiErrors';
import { formatDateTimeIst, formatInr, formatPrice } from '@/utils/format';
import type { UserProfile } from '@/types/auth';

type Tab = 'overview' | 'users' | 'instruments' | 'orders' | 'trades' | 'audit';
const TABS: { value: Tab; label: string }[] = [
  { value: 'overview', label: 'Overview' },
  { value: 'users', label: 'Users' },
  { value: 'instruments', label: 'Instruments' },
  { value: 'orders', label: 'Orders' },
  { value: 'trades', label: 'Trades' },
  { value: 'audit', label: 'Audit log' },
];

/** Administrator dashboard. Every action is checked again by the backend (ADMIN role) and audited there. */
export function AdminPage() {
  const [params, setParams] = useSearchParams();
  const tab = (TABS.find((t) => t.value === params.get('tab'))?.value ?? 'overview') as Tab;
  return (
    <div className="mx-auto max-w-7xl space-y-3">
      <div className="flex flex-wrap items-end justify-between gap-2">
        <div>
          <h1 className="text-base font-semibold">Administration</h1>
          <p className="text-fg-muted">Monitoring and controls. Every change is written to the audit log.</p>
        </div>
        <div className="w-full max-w-xl">
          <Segmented label="Admin section" value={tab} onChange={(t) => setParams(t === 'overview' ? {} : { tab: t })} options={TABS} />
        </div>
      </div>
      {tab === 'overview' && <Overview />}
      {tab === 'users' && <Users />}
      {tab === 'instruments' && <Instruments />}
      {tab === 'orders' && <Orders />}
      {tab === 'trades' && <Trades />}
      {tab === 'audit' && <Audit />}
    </div>
  );
}

// ------------------------------------------------------------------ overview

function Overview() {
  const system = useQuery({ queryKey: ['admin', 'system'], queryFn: ({ signal }) => adminApi.system(signal), refetchInterval: 10_000 });
  const recon = useQuery({ queryKey: ['admin', 'reconciliation'], queryFn: ({ signal }) => adminApi.reconciliation(signal), refetchInterval: 60_000 });
  const s = system.data;
  if (!s) return system.error ? <ErrorState error={system.error} onRetry={() => system.refetch()} /> : <SkeletonRows rows={8} />;
  return (
    <div className="space-y-3">
      <div className="grid grid-cols-2 gap-px overflow-hidden rounded-sm border border-line bg-line md:grid-cols-4 lg:grid-cols-8">
        <Stat label="Status" value={s.status} tone={s.status === 'UP' ? 'up' : 'down'} />
        <Stat label="Users" value={String(s.activity.users)} />
        <Stat label="Orders today" value={String(s.activity.ordersToday)} />
        <Stat label="Trades today" value={String(s.activity.tradesToday)} />
        <Stat label="Turnover today" value={formatInr(s.activity.turnoverToday)} />
        <Stat label="Open orders" value={String(s.trading.openOrders)} />
        <Stat label="WebSocket sessions" value={String(s.trading.webSocketSessions)} />
        <Stat label="Outbox backlog" value={String(s.trading.outboxPending)} tone={s.trading.outboxOldestPendingSeconds > 60 ? 'down' : undefined} />
      </div>
      <div className="grid gap-3 lg:grid-cols-3">
        <Panel title="Components">
          <ul className="space-y-1">
            {Object.entries(s.components).map(([name, status]) => (
              <li key={name} className="flex justify-between">
                <span>{name}</span>
                <span className={status === 'UP' ? 'text-up' : 'text-down'}>{status}</span>
              </li>
            ))}
          </ul>
        </Panel>
        <Panel title="Trading engine">
          <dl className="space-y-1">
            <Row label="Matching engine">{s.trading.engineRunning ? 'Running' : 'Stopped'}</Row>
            <Row label="Instruments">{s.trading.instruments}</Row>
            <Row label="Halted">{s.trading.tradingHalted.length ? s.trading.tradingHalted.join(', ') : 'None'}</Row>
            <Row label="Oldest unpublished event">{`${s.trading.outboxOldestPendingSeconds} s`}</Row>
            <Row label="Disabled users">{s.activity.disabledUsers}</Row>
          </dl>
        </Panel>
        <Panel title="Runtime">
          <dl className="space-y-1">
            <Row label="Uptime">{`${Math.floor(s.runtime.uptimeSeconds / 3600)} h ${Math.floor((s.runtime.uptimeSeconds % 3600) / 60)} min`}</Row>
            <Row label="Heap">{`${s.runtime.heapUsedMb} / ${s.runtime.heapMaxMb} MB`}</Row>
            <Row label="Threads">{s.runtime.threads}</Row>
            <Row label="CPUs">{s.runtime.processors}</Row>
            <Row label="Java">{s.runtime.javaVersion}</Row>
          </dl>
        </Panel>
      </div>
      <Panel title="Ledger reconciliation">
        {!recon.data ? (
          recon.error ? <ErrorState error={recon.error} onRetry={() => recon.refetch()} /> : <SkeletonRows rows={2} />
        ) : (
          <div className="space-y-1">
            <p className={recon.data.consistent ? 'text-up' : 'text-down'}>
              {recon.data.consistent ? 'Consistent: balances, ledger, open orders and positions agree.' : 'INCONSISTENT'}
            </p>
            <p className="text-fg-muted">
              {recon.data.accountsChecked} accounts and {recon.data.positionsChecked} positions checked at {formatDateTimeIst(recon.data.checkedAt)};
              ledger total {recon.data.ledgerGrandTotal}; virtual money issued {formatInr(recon.data.totalMoneyIssued)}.
            </p>
            {recon.data.problems.map((p) => <p key={p} className="text-down">{p}</p>)}
          </div>
        )}
      </Panel>
    </div>
  );
}

// ------------------------------------------------------------------ users

function Users() {
  const client = useQueryClient();
  const me = useAuthStore((s) => s.user?.id);
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [pending, setPending] = useState<UserProfile | null>(null);
  const users = useQuery({
    queryKey: ['admin', 'users', query, page],
    queryFn: ({ signal }) => adminApi.users(query.trim(), page, signal),
    placeholderData: keepPreviousData,
  });
  const toggle = useMutation({
    mutationFn: (u: UserProfile) => adminApi.setUserEnabled(u.id, !u.enabled),
    onSuccess: (u) => toast.success(u.enabled ? 'User enabled' : 'User disabled', `${u.email}${u.enabled ? '' : ' was signed out everywhere'}`),
    onError: (e) => toast.error('Change not applied', describeError(e)),
    onSettled: () => {
      setPending(null);
      void client.invalidateQueries({ queryKey: ['admin'] });
    },
  });
  return (
    <Panel
      title="Users"
      actions={<Search value={query} onChange={(v) => { setQuery(v); setPage(0); }} label="Search users by e-mail or name" />}
    >
      {!users.data ? (
        users.error ? <ErrorState error={users.error} onRetry={() => users.refetch()} /> : <SkeletonRows rows={8} />
      ) : users.data.content.length === 0 ? (
        <EmptyState title="No users match" />
      ) : (
        <>
          <Table head={['E-mail', 'Name', 'Role', 'Joined', 'Status', '']}>
            {users.data.content.map((u) => (
              <tr key={u.id} className="border-b border-line/60">
                <td className="py-1.5 pr-3">{u.email}</td>
                <td className="py-1.5 pr-3">{u.displayName}</td>
                <td className="py-1.5 pr-3 text-fg-muted">{u.role}</td>
                <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(u.createdAt)}</td>
                <td className={`py-1.5 pr-3 ${u.enabled ? 'text-up' : 'text-down'}`}>{u.enabled ? 'Active' : 'Disabled'}</td>
                <td className="py-1.5 text-right">
                  {u.id === me ? (
                    <span className="text-[11px] text-fg-muted">You</span>
                  ) : (
                    <button type="button" onClick={() => setPending(u)} className={actionBtn}>
                      {u.enabled ? 'Disable' : 'Enable'}
                    </button>
                  )}
                </td>
              </tr>
            ))}
          </Table>
          <Pager page={page} totalPages={users.data.totalPages} totalElements={users.data.totalElements} onChange={setPage} />
        </>
      )}
      <ConfirmDialog
        open={pending !== null}
        title={pending?.enabled ? 'Disable user?' : 'Enable user?'}
        confirmLabel={pending?.enabled ? 'Disable' : 'Enable'}
        tone={pending?.enabled ? 'danger' : 'default'}
        busy={toggle.isPending}
        onConfirm={() => pending && toggle.mutate(pending)}
        onCancel={() => setPending(null)}
      >
        {pending?.enabled
          ? `${pending.email} will be signed out on every device immediately and cannot sign in until re-enabled. Open orders stay in the book.`
          : `${pending?.email} will be able to sign in again.`}
      </ConfirmDialog>
    </Panel>
  );
}

// ------------------------------------------------------------------ instruments

function Instruments() {
  const client = useQueryClient();
  const [pending, setPending] = useState<AdminInstrument | null>(null);
  const instruments = useQuery({ queryKey: ['admin', 'instruments'], queryFn: ({ signal }) => adminApi.instruments(signal) });
  const toggle = useMutation({
    mutationFn: (i: AdminInstrument) => adminApi.setTradingEnabled(i.symbol, !i.tradingEnabled),
    onSuccess: (i) => toast.success(i.tradingEnabled ? 'Trading resumed' : 'Trading halted', i.symbol),
    onError: (e) => toast.error('Change not applied', describeError(e)),
    onSettled: () => {
      setPending(null);
      void client.invalidateQueries({ queryKey: ['admin'] });
      void client.invalidateQueries({ queryKey: ['instrument'] });
    },
  });
  return (
    <Panel title="Instruments">
      {!instruments.data ? (
        instruments.error ? <ErrorState error={instruments.error} onRetry={() => instruments.refetch()} /> : <SkeletonRows rows={10} />
      ) : (
        <Table head={['Symbol', 'Company', 'Sector', 'Tick', 'Lot', 'Trading', '']}>
          {instruments.data.map((i) => (
            <tr key={i.symbol} className="border-b border-line/60">
              <td className="py-1.5 pr-3 font-semibold">{i.symbol}</td>
              <td className="max-w-[260px] truncate py-1.5 pr-3 text-fg-muted">{i.name}</td>
              <td className="py-1.5 pr-3 text-fg-muted">{i.sector}</td>
              <td className="num py-1.5 pr-3 font-mono">{formatPrice(i.tickSize)}</td>
              <td className="num py-1.5 pr-3 font-mono">{i.lotSize}</td>
              <td className={`py-1.5 pr-3 ${i.tradingEnabled ? 'text-up' : 'text-down'}`}>{i.tradingEnabled ? 'Open' : 'Halted'}</td>
              <td className="py-1.5 text-right">
                <button type="button" onClick={() => setPending(i)} className={actionBtn}>{i.tradingEnabled ? 'Halt' : 'Resume'}</button>
              </td>
            </tr>
          ))}
        </Table>
      )}
      <ConfirmDialog
        open={pending !== null}
        title={pending?.tradingEnabled ? `Halt trading in ${pending.symbol}?` : `Resume trading in ${pending?.symbol}?`}
        confirmLabel={pending?.tradingEnabled ? 'Halt trading' : 'Resume trading'}
        tone={pending?.tradingEnabled ? 'danger' : 'default'}
        busy={toggle.isPending}
        onConfirm={() => pending && toggle.mutate(pending)}
        onCancel={() => setPending(null)}
      >
        {pending?.tradingEnabled
          ? 'New orders will be refused. Resting orders stay in the book and can still be cancelled. Prices keep updating.'
          : 'New orders will be accepted again.'}
      </ConfirmDialog>
    </Panel>
  );
}

// ------------------------------------------------------------------ orders and trades

function Orders() {
  const [symbol, setSymbol] = useState('');
  const [status, setStatus] = useState('');
  const [trader, setTrader] = useState('');
  const [page, setPage] = useState(0);
  const orders = useQuery({
    queryKey: ['admin', 'orders', symbol, status, trader, page],
    queryFn: ({ signal }) => adminApi.orders({ symbol: symbol.trim(), status, trader: trader.trim(), page }, signal),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });
  return (
    <Panel
      title="All orders"
      actions={
        <div className="flex gap-2">
          <Search value={symbol} onChange={(v) => { setSymbol(v); setPage(0); }} label="Filter by symbol" placeholder="Symbol…" />
          <Search value={trader} onChange={(v) => { setTrader(v); setPage(0); }} label="Filter by trader" placeholder="Trader…" />
          <select aria-label="Filter by status" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }}
            className="h-6 rounded-sm border border-line bg-surface-2 px-1 text-[12px]">
            <option value="">All statuses</option>
            {['OPEN', 'PARTIALLY_FILLED', 'FILLED', 'CANCELLED', 'REJECTED'].map((s) => <option key={s} value={s}>{s}</option>)}
          </select>
        </div>
      }
    >
      {!orders.data ? (
        orders.error ? <ErrorState error={orders.error} onRetry={() => orders.refetch()} /> : <SkeletonRows rows={10} />
      ) : orders.data.content.length === 0 ? (
        <EmptyState title="No orders match" />
      ) : (
        <>
          <Table head={['Placed', 'Trader', 'Symbol', 'Side', 'Type', 'Qty', 'Filled', 'Price', 'Status']}>
            {orders.data.content.map((o) => (
              <tr key={o.orderId} className="border-b border-line/60">
                <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(o.createdAt)}</td>
                <td className="py-1.5 pr-3">{o.trader}{o.accountKind === 'MARKET_MAKER' && <span className="ml-1 text-[10px] text-warn">SIMULATED</span>}</td>
                <td className="py-1.5 pr-3 font-semibold">{o.symbol}</td>
                <td className="py-1.5 pr-3"><SideLabel side={o.side} /></td>
                <td className="py-1.5 pr-3 text-fg-muted">{o.type}</td>
                <td className="num py-1.5 pr-3 font-mono">{o.quantity}</td>
                <td className="num py-1.5 pr-3 font-mono">{o.filledQuantity}</td>
                <td className="num py-1.5 pr-3 font-mono">{o.limitPrice ? formatPrice(o.limitPrice) : 'MKT'}</td>
                <td className="py-1.5 pr-3">{o.status}{o.rejectReason ? ` (${o.rejectReason})` : ''}</td>
              </tr>
            ))}
          </Table>
          <Pager page={page} totalPages={orders.data.totalPages} totalElements={orders.data.totalElements} onChange={setPage} />
        </>
      )}
    </Panel>
  );
}

function Trades() {
  const [symbol, setSymbol] = useState('');
  const [page, setPage] = useState(0);
  const trades = useQuery({
    queryKey: ['admin', 'trades', symbol, page],
    queryFn: ({ signal }) => adminApi.trades({ symbol: symbol.trim(), page }, signal),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });
  return (
    <Panel title="All trades" actions={<Search value={symbol} onChange={(v) => { setSymbol(v); setPage(0); }} label="Filter by symbol" placeholder="Symbol…" />}>
      {!trades.data ? (
        trades.error ? <ErrorState error={trades.error} onRetry={() => trades.refetch()} /> : <SkeletonRows rows={10} />
      ) : trades.data.content.length === 0 ? (
        <EmptyState title="No trades yet" />
      ) : (
        <>
          <Table head={['Executed', 'Symbol', 'Qty', 'Price', 'Value', 'Buyer', 'Seller', 'Aggressor']}>
            {trades.data.content.map((t) => (
              <tr key={t.tradeId} className="border-b border-line/60">
                <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(t.executedAt)}</td>
                <td className="py-1.5 pr-3 font-semibold">{t.symbol}</td>
                <td className="num py-1.5 pr-3 font-mono">{t.quantity}</td>
                <td className="num py-1.5 pr-3 font-mono">{formatPrice(t.price)}</td>
                <td className="num py-1.5 pr-3 font-mono">{formatInr(t.value)}</td>
                <td className="py-1.5 pr-3">{t.buyer}</td>
                <td className="py-1.5 pr-3">{t.seller}</td>
                <td className="py-1.5 pr-3"><SideLabel side={t.takerSide} /></td>
              </tr>
            ))}
          </Table>
          <Pager page={page} totalPages={trades.data.totalPages} totalElements={trades.data.totalElements} onChange={setPage} />
        </>
      )}
    </Panel>
  );
}

function Audit() {
  const [page, setPage] = useState(0);
  const audit = useQuery({ queryKey: ['admin', 'audit', page], queryFn: ({ signal }) => adminApi.audit(page, signal), placeholderData: keepPreviousData });
  return (
    <Panel title="Audit log">
      {!audit.data ? (
        audit.error ? <ErrorState error={audit.error} onRetry={() => audit.refetch()} /> : <SkeletonRows rows={10} />
      ) : (
        <>
          <Table head={['Time', 'Action', 'Entity', 'Details', 'Correlation']}>
            {audit.data.content.map((a) => (
              <tr key={a.id} className="border-b border-line/60 align-top">
                <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(a.occurredAt)}</td>
                <td className="py-1.5 pr-3 font-semibold">{a.action}</td>
                <td className="py-1.5 pr-3 text-fg-muted">{a.entityType}</td>
                <td className="max-w-[380px] truncate py-1.5 pr-3 font-mono text-[11px]" title={JSON.stringify(a.details)}>{JSON.stringify(a.details)}</td>
                <td className="py-1.5 pr-3 font-mono text-[11px] text-fg-muted">{a.correlationId?.slice(0, 8) ?? '—'}</td>
              </tr>
            ))}
          </Table>
          <Pager page={page} totalPages={audit.data.totalPages} totalElements={audit.data.totalElements} onChange={setPage} />
        </>
      )}
    </Panel>
  );
}

// ------------------------------------------------------------------ small pieces

const actionBtn = 'rounded-sm border border-line px-2 py-0.5 text-[11px] text-fg-muted hover:border-accent/50 hover:text-fg';

function Stat({ label, value, tone }: { label: string; value: string; tone?: 'up' | 'down' }) {
  return (
    <div className="bg-surface px-3 py-2">
      <p className="text-[10px] uppercase tracking-wider text-fg-muted">{label}</p>
      <p className={`num font-mono text-base font-semibold ${tone === 'up' ? 'text-up' : tone === 'down' ? 'text-down' : ''}`}>{value}</p>
    </div>
  );
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-fg-muted">{label}</dt>
      <dd className="text-right">{children}</dd>
    </div>
  );
}

function Search({ value, onChange, label, placeholder = 'Search…' }: { value: string; onChange: (v: string) => void; label: string; placeholder?: string }) {
  return (
    <input aria-label={label} placeholder={placeholder} value={value} onChange={(e) => onChange(e.target.value)}
      className="h-6 w-36 rounded-sm border border-line bg-surface-2 px-2 text-[12px] outline-none focus:border-accent" />
  );
}

function Table({ head, children }: { head: string[]; children: ReactNode }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[760px] text-left text-[12px]">
        <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
          <tr className="border-b border-line">{head.map((h, i) => <th key={i} className="py-1.5 pr-3 font-medium">{h}</th>)}</tr>
        </thead>
        <tbody>{children}</tbody>
      </table>
    </div>
  );
}
