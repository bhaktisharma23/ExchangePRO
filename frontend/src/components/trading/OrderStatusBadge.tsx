import type { OrderSide, OrderStatus } from '@/types/trading';
import { isDecimal, sign } from '@/utils/decimal';

const statusStyle: Record<OrderStatus, string> = {
  OPEN: 'border-accent/40 text-accent',
  PARTIALLY_FILLED: 'border-warn/40 text-warn',
  FILLED: 'border-up/40 text-up',
  CANCELLED: 'border-line text-fg-muted',
  REJECTED: 'border-down/40 text-down',
};

const statusLabel: Record<OrderStatus, string> = {
  OPEN: 'Open',
  PARTIALLY_FILLED: 'Partial',
  FILLED: 'Filled',
  CANCELLED: 'Cancelled',
  REJECTED: 'Rejected',
};

export function OrderStatusBadge({ status }: { status: OrderStatus }) {
  return (
    <span className={`inline-block rounded-sm border px-1.5 py-px text-[10px] font-bold uppercase ${statusStyle[status]}`}>
      {statusLabel[status]}
    </span>
  );
}

export function SideLabel({ side }: { side: OrderSide }) {
  return <span className={`font-bold ${side === 'BUY' ? 'text-up' : 'text-down'}`}>{side}</span>;
}

/** A signed money amount coloured green/red ("+₹200.00"). */
export function PnlText({ value, children }: { value: string | undefined; children: string }) {
  const n = value !== undefined && isDecimal(value) ? sign(value) : 0;
  const cls = n > 0 ? 'text-up' : n < 0 ? 'text-down' : 'text-fg-muted';
  return <span className={`num font-mono ${cls}`}>{children}</span>;
}
