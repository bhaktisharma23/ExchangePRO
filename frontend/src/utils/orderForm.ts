import { compare, isDecimal, isMultipleOf, multiply, sign } from './decimal';
import type { OrderSide, OrderType } from '@/types/trading';

export const MAX_ORDER_QUANTITY = 1_000_000; // same fat-finger guard as the matching engine

export interface OrderFormInput {
  side: OrderSide;
  type: OrderType;
  quantity: string;
  limitPrice: string;
}

export interface OrderFormContext {
  tickSize: string;
  lotSize: number;
  /** Best ask (for BUY) / best bid (for SELL) used to estimate a MARKET order; may be missing. */
  referencePrice?: string;
  availableCash?: string;
  availableShares?: number;
}

export interface OrderFormCheck {
  errors: { quantity?: string; limitPrice?: string };
  /** quantity x price, exact; for MARKET an estimate at the reference price. */
  estimatedValue?: string;
  /** Problems the server would also reject (insufficient cash/shares); shown, and block submission. */
  blocking?: string;
  /** Informational ("estimate only"). */
  note?: string;
  valid: boolean;
}

/** Client-side check of an order. The server re-checks everything; this only gives early, clear feedback. */
export function checkOrder(input: OrderFormInput, ctx: OrderFormContext): OrderFormCheck {
  const errors: OrderFormCheck['errors'] = {};
  const q = input.quantity.trim();
  let quantity = 0;
  if (!/^\d+$/.test(q) || Number(q) <= 0) {
    errors.quantity = 'Enter a whole number of shares';
  } else {
    quantity = Number(q);
    if (quantity > MAX_ORDER_QUANTITY) errors.quantity = `At most ${MAX_ORDER_QUANTITY.toLocaleString('en-IN')} shares`;
    else if (quantity % ctx.lotSize !== 0) errors.quantity = `Must be a multiple of the lot size (${ctx.lotSize})`;
  }

  let price: string | undefined;
  if (input.type === 'LIMIT') {
    const p = input.limitPrice.trim();
    if (!isDecimal(p, 2) || sign(p) <= 0) errors.limitPrice = 'Enter a positive price';
    else if (!isMultipleOf(p, ctx.tickSize)) errors.limitPrice = `Must be a multiple of the tick size (${Number(ctx.tickSize).toFixed(2)})`;
    else price = p;
  } else {
    price = ctx.referencePrice;
  }

  const estimatedValue = !errors.quantity && price !== undefined ? multiply(price, quantity) : undefined;
  let blocking: string | undefined;
  if (!errors.quantity) {
    if (input.side === 'SELL' && ctx.availableShares !== undefined && quantity > ctx.availableShares) {
      blocking = `You can sell at most ${ctx.availableShares} share(s)`;
    } else if (input.side === 'BUY' && input.type === 'LIMIT' && estimatedValue && ctx.availableCash !== undefined
        && compare(estimatedValue, ctx.availableCash) > 0) {
      blocking = 'Not enough available cash for this order';
    }
  }
  const note = input.type === 'MARKET'
    ? price === undefined
      ? 'No orders on the other side right now: a market order would be rejected.'
      : 'Estimate at the best current price; a market order fills at whatever prices are available.'
    : undefined;

  return {
    errors,
    estimatedValue,
    blocking,
    note,
    valid: Object.keys(errors).length === 0 && !blocking,
  };
}
