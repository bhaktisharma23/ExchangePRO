import { useState } from 'react';
import { Link } from 'react-router-dom';
import { X } from 'lucide-react';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { OrderStatusBadge, SideLabel } from './OrderStatusBadge';
import { useCancelOrder } from '@/hooks/useTrading';
import { toast } from '@/stores/toastStore';
import { describeError } from '@/utils/apiErrors';
import { formatDateTimeIst, formatInr, formatPrice } from '@/utils/format';
import { describeRejectReason, type Order } from '@/types/trading';

interface OrdersTableProps {
  orders: Order[];
  /** Show the Cancel column (open orders). */
  cancellable?: boolean;
  compact?: boolean;
}

/** Orders with status and fills. Open orders can be cancelled after confirmation. */
export function OrdersTable({ orders, cancellable = false, compact = false }: OrdersTableProps) {
  const cancel = useCancelOrder();
  const [pending, setPending] = useState<Order | null>(null);

  function confirmCancel() {
    if (!pending) return;
    const order = pending;
    cancel.mutate(order.orderId, {
      onSuccess: (o) => toast.info('Order cancelled', `${o.side} ${o.cancelledQuantity} ${o.symbol} cancelled; reserved funds released`),
      onError: (e) => toast.error('Could not cancel the order', describeError(e)),
      onSettled: () => setPending(null),
    });
  }

  return (
    <>
      <div className="overflow-x-auto">
        <table className={`w-full text-left ${compact ? 'min-w-[560px] text-[12px]' : 'min-w-[860px]'}`}>
          <thead className="text-[10px] uppercase tracking-wider text-fg-muted">
            <tr className="border-b border-line">
              {!compact && <th className="py-1.5 pr-3 font-medium">Placed</th>}
              <th className="py-1.5 pr-3 font-medium">Symbol</th>
              <th className="py-1.5 pr-3 font-medium">Side</th>
              <th className="py-1.5 pr-3 font-medium">Type</th>
              <th className="py-1.5 pr-3 text-right font-medium">Qty</th>
              <th className="py-1.5 pr-3 text-right font-medium">Filled</th>
              <th className="py-1.5 pr-3 text-right font-medium">Price</th>
              <th className="py-1.5 pr-3 text-right font-medium">Avg</th>
              {!compact && <th className="py-1.5 pr-3 text-right font-medium">Reserved</th>}
              <th className="py-1.5 pr-3 font-medium">Status</th>
              {cancellable && <th className="py-1.5 font-medium"><span className="sr-only">Actions</span></th>}
            </tr>
          </thead>
          <tbody>
            {orders.map((o) => (
              <tr key={o.orderId} className="border-b border-line/60 hover:bg-surface-2">
                {!compact && <td className="py-1.5 pr-3 text-fg-muted">{formatDateTimeIst(o.createdAt)}</td>}
                <td className="py-1.5 pr-3">
                  <Link to={`/trade/${encodeURIComponent(o.symbol)}`} className="font-semibold hover:text-accent">
                    {o.symbol}
                  </Link>
                </td>
                <td className="py-1.5 pr-3"><SideLabel side={o.side} /></td>
                <td className="py-1.5 pr-3 text-fg-muted">{o.type}</td>
                <td className="num py-1.5 pr-3 text-right font-mono">{o.quantity}</td>
                <td className="num py-1.5 pr-3 text-right font-mono">{o.filledQuantity}</td>
                <td className="num py-1.5 pr-3 text-right font-mono">{o.limitPrice ? formatPrice(o.limitPrice) : 'MKT'}</td>
                <td className="num py-1.5 pr-3 text-right font-mono">{o.averagePrice ? formatPrice(o.averagePrice) : '—'}</td>
                {!compact && (
                  <td className="num py-1.5 pr-3 text-right font-mono text-fg-muted">
                    {o.side === 'BUY' && o.openQuantity > 0 ? formatInr(o.reservedAmount) : '—'}
                  </td>
                )}
                <td className="py-1.5 pr-3">
                  <OrderStatusBadge status={o.status} />
                  {o.status === 'REJECTED' && (
                    <span className="ml-1.5 text-[11px] text-fg-muted">{describeRejectReason(o.rejectReason)}</span>
                  )}
                </td>
                {cancellable && (
                  <td className="py-1.5 text-right">
                    <button
                      type="button"
                      onClick={() => setPending(o)}
                      aria-label={`Cancel ${o.side} ${o.symbol} order`}
                      className="inline-flex items-center gap-1 rounded-sm border border-line px-1.5 py-0.5 text-[11px] text-fg-muted hover:border-down/50 hover:text-down"
                    >
                      <X className="h-3 w-3" aria-hidden /> Cancel
                    </button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <ConfirmDialog
        open={pending !== null}
        title="Cancel order?"
        confirmLabel="Cancel order"
        cancelLabel="Keep order"
        tone="danger"
        busy={cancel.isPending}
        onConfirm={confirmCancel}
        onCancel={() => setPending(null)}
      >
        {pending && (
          <p>
            {pending.side} {pending.openQuantity} of {pending.quantity} {pending.symbol}
            {pending.limitPrice ? ` at ₹${formatPrice(pending.limitPrice)}` : ''} will be removed from the order book.
            {pending.side === 'BUY' ? ' Its reserved funds are released.' : ' Its reserved shares are released.'}
          </p>
        )}
      </ConfirmDialog>
    </>
  );
}
