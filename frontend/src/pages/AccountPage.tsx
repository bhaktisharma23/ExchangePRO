import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Panel } from '@/components/ui/Panel';
import { KeyValueList } from '@/components/ui/KeyValueList';
import { FormAlert } from '@/components/ui/FormAlert';
import { Pager } from '@/components/ui/Pager';
import { EmptyState, ErrorState, SkeletonRows } from '@/components/ui/States';
import { PnlText } from '@/components/trading/OrderStatusBadge';
import { useMyAccount } from '@/hooks/useAccount';
import { useLedger } from '@/hooks/useTrading';
import { useAuthStore } from '@/stores/authStore';
import { formatDateTimeIst, formatInr } from '@/utils/format';
import { describeError } from '@/utils/apiErrors';
import type { LedgerEntry } from '@/types/trading';

/** The signed-in user's virtual balances and account statement (double-entry ledger lines). */
export function AccountPage() {
  const user = useAuthStore((s) => s.user);
  if (!user) return null;

  return (
    <div className="mx-auto max-w-6xl space-y-4">
      <div>
        <h1 className="text-base font-semibold">Account</h1>
        <p className="text-fg-muted">
          Virtual funds only. Balances cannot be withdrawn or converted to real money.{' '}
          <Link to="/settings" className="text-accent hover:underline">Profile and settings</Link>
        </p>
      </div>
      {user.role === 'USER' ? (
        <div className="grid gap-4 lg:grid-cols-[320px_1fr]">
          <BalancePanel />
          <StatementPanel />
        </div>
      ) : (
        <Panel title="Virtual balance">
          <p className="text-fg-muted">Administrator accounts monitor the platform and do not hold a trading account.</p>
        </Panel>
      )}
    </div>
  );
}

function BalancePanel() {
  const { data, isPending, error } = useMyAccount();
  return (
    <Panel title="Virtual balance">
      {isPending && (
        <div role="status" className="h-24 animate-pulse rounded-sm bg-surface-2">
          <span className="sr-only">Loading balance</span>
        </div>
      )}
      {error && <FormAlert message={describeError(error)} />}
      {data && (
        <>
          <p className="text-[11px] uppercase tracking-wider text-fg-muted">Available to trade</p>
          <p className="num mb-4 font-mono text-2xl font-semibold" data-testid="available-balance">
            {formatInr(data.availableBalance)}
          </p>
          <KeyValueList
            items={[
              { label: 'Reserved for open orders', value: formatInr(data.reservedBalance) },
              { label: 'Total cash', value: formatInr(data.totalBalance) },
              { label: 'Currency', value: data.currency },
            ]}
          />
        </>
      )}
    </Panel>
  );
}

const TYPE_LABEL: Record<LedgerEntry['type'], string> = {
  OPENING_BALANCE: 'Opening balance',
  ORDER_RESERVE: 'Reserved',
  ORDER_RELEASE: 'Released',
  TRADE_SETTLEMENT: 'Trade',
};

/** Every cash movement: each line is one side of a balanced double-entry ledger transaction. */
function StatementPanel() {
  const [page, setPage] = useState(0);
  const ledger = useLedger(page);
  return (
    <Panel title="Account statement">
      {ledger.data === undefined ? (
        ledger.error ? <ErrorState error={ledger.error} onRetry={() => ledger.refetch()} /> : <SkeletonRows rows={6} />
      ) : ledger.data.content.length === 0 ? (
        <EmptyState title="No entries yet" />
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[560px] text-left text-[12px]">
              <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
                <tr className="border-b border-line">
                  <th className="py-1.5 pr-3 font-medium">Time</th>
                  <th className="py-1.5 pr-3 font-medium">Type</th>
                  <th className="py-1.5 pr-3 font-medium">Bucket</th>
                  <th className="py-1.5 pr-3 font-medium">Description</th>
                  <th className="py-1.5 text-right font-medium">Amount</th>
                </tr>
              </thead>
              <tbody>
                {ledger.data.content.map((e) => (
                  <tr key={e.entryId} className="border-b border-line/60">
                    <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(e.createdAt)}</td>
                    <td className="py-1.5 pr-3">{TYPE_LABEL[e.type]}</td>
                    <td className="py-1.5 pr-3 text-fg-muted">{e.bucket === 'CASH_RESERVED' ? 'Reserved' : 'Available'}</td>
                    <td className="max-w-[260px] truncate py-1.5 pr-3 text-fg-muted">{e.description}</td>
                    <td className="py-1.5 text-right"><PnlText value={e.amount}>{formatInr(e.amount)}</PnlText></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pager page={page} totalPages={ledger.data.totalPages} totalElements={ledger.data.totalElements} onChange={setPage} />
        </>
      )}
    </Panel>
  );
}
