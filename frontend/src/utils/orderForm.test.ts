import { describe, expect, it } from 'vitest';
import { checkOrder, type OrderFormContext } from './orderForm';

const ctx: OrderFormContext = { tickSize: '0.0500', lotSize: 1, referencePrice: '1500.05', availableCash: '10000.0000', availableShares: 5 };

describe('checkOrder', () => {
  it('computes the exact value of a valid limit order', () => {
    const r = checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '3', limitPrice: '1500.05' }, ctx);
    expect(r.valid).toBe(true);
    expect(r.estimatedValue).toBe('4500.1500');
  });

  it('rejects bad quantities and prices', () => {
    expect(checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '1.5', limitPrice: '10' }, ctx).errors.quantity).toMatch(/whole number/);
    expect(checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '0', limitPrice: '10' }, ctx).errors.quantity).toBeDefined();
    expect(checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '1', limitPrice: '10.03' }, ctx).errors.limitPrice).toMatch(/tick size \(0.05\)/);
    expect(checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '1', limitPrice: '-1' }, ctx).errors.limitPrice).toBeDefined();
    expect(checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '3', limitPrice: '1' }, { ...ctx, lotSize: 2 }).errors.quantity).toMatch(/lot size \(2\)/);
  });

  it('blocks a limit buy that costs more than the available cash', () => {
    const r = checkOrder({ side: 'BUY', type: 'LIMIT', quantity: '7', limitPrice: '1500' }, ctx);
    expect(r.blocking).toMatch(/Not enough available cash/);
    expect(r.valid).toBe(false);
  });

  it('blocks selling more shares than are available', () => {
    const r = checkOrder({ side: 'SELL', type: 'MARKET', quantity: '6', limitPrice: '' }, ctx);
    expect(r.blocking).toMatch(/at most 5/);
  });

  it('estimates market orders and warns when there is no liquidity', () => {
    const r = checkOrder({ side: 'BUY', type: 'MARKET', quantity: '2', limitPrice: '' }, ctx);
    expect(r.estimatedValue).toBe('3000.1000');
    expect(r.note).toMatch(/Estimate/);
    const none = checkOrder({ side: 'BUY', type: 'MARKET', quantity: '2', limitPrice: '' }, { ...ctx, referencePrice: undefined });
    expect(none.note).toMatch(/would be rejected/);
    expect(none.valid).toBe(true); // the server decides
  });
});
