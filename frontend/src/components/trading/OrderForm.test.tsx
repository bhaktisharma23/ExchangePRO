import { describe, expect, it, beforeEach } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { OrderForm } from './OrderForm';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, headerOf, json, mockFetchRoutes } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';
import { usePreferences } from '@/stores/preferencesStore';
import { useToastStore } from '@/stores/toastStore';
import type { Order } from '@/types/trading';

const order = (overrides: Partial<Order> = {}): Order => ({
  orderId: 'o-1', symbol: 'INFY', side: 'BUY', type: 'LIMIT', quantity: 3, limitPrice: '1500.0500', status: 'OPEN',
  filledQuantity: 0, openQuantity: 3, cancelledQuantity: 0, reservedAmount: '4500.1500',
  createdAt: '2026-11-29T10:00:00Z', updatedAt: '2026-11-29T10:00:00Z', ...overrides,
});

function renderForm(props: Partial<Parameters<typeof OrderForm>[0]> = {}) {
  return renderWithProviders(
    <OrderForm symbol="INFY" tickSize="0.0500" lotSize={1} bestBid="1500.0000" bestAsk="1500.0500"
      lastPrice="1500.0000" availableCash="100000.0000" availableShares={0} {...props} />,
  );
}

describe('OrderForm', () => {
  beforeEach(() => {
    useAuthStore.getState().setSession(authResponse());
    usePreferences.getState().set({ confirmOrders: true, defaultOrderType: 'LIMIT' });
    useToastStore.setState({ toasts: [] });
  });

  it('prefills the best ask, shows the exact value, confirms and places the order with an Idempotency-Key', async () => {
    const fetchMock = mockFetchRoutes({ 'POST /api/v1/orders': json(order(), 201) });
    renderForm();
    const user = userEvent.setup();

    expect(screen.getByLabelText('Limit price (₹)')).toHaveValue('1500.05');
    await user.clear(screen.getByLabelText('Quantity'));
    await user.type(screen.getByLabelText('Quantity'), '3');
    expect(screen.getByText('₹4,500.15')).toBeInTheDocument(); // 3 x 1500.05, exact

    await user.click(screen.getByRole('button', { name: 'Buy INFY' }));
    expect(screen.getByRole('dialog', { name: 'Confirm buy order' })).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled(); // nothing is sent before confirmation

    await user.click(screen.getByRole('button', { name: 'Buy 3 INFY' }));

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const init = fetchMock.mock.calls[0]![1] as RequestInit;
    expect(JSON.parse(init.body as string)).toEqual({ symbol: 'INFY', side: 'BUY', type: 'LIMIT', quantity: 3, limitPrice: '1500.05' });
    expect(headerOf(init, 'Idempotency-Key')).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => expect(useToastStore.getState().toasts[0]?.title).toBe('Order placed'));
  });

  it('retries a request whose outcome is unknown with the SAME Idempotency-Key', async () => {
    usePreferences.getState().set({ confirmOrders: false });
    const fetchMock = mockFetchRoutes({
      'POST /api/v1/orders': [
        () => Promise.reject(new TypeError('Failed to fetch')), // connection lost: did the order arrive?
        json(order({ status: 'FILLED', filledQuantity: 1, openQuantity: 0, averagePrice: '1500.0500', quantity: 1 }), 201),
      ],
    });
    renderForm();

    await userEvent.setup().click(screen.getByRole('button', { name: 'Buy INFY' }));

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2), { timeout: 3000 });
    const keys = fetchMock.mock.calls.map((c) => headerOf(c[1] as RequestInit, 'Idempotency-Key'));
    expect(keys[0]).toBeDefined();
    expect(keys[1]).toBe(keys[0]);
    await waitFor(() => expect(useToastStore.getState().toasts[0]?.title).toBe('Order filled'));
  });

  it('blocks a limit buy that needs more cash than is available', async () => {
    const fetchMock = mockFetchRoutes({});
    renderForm({ availableCash: '1000.0000' });
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Buy INFY' }));

    expect(screen.getByText('Not enough available cash for this order')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('validates tick size and explains server rejections', async () => {
    usePreferences.getState().set({ confirmOrders: false });
    mockFetchRoutes({
      'POST /api/v1/orders': json(order({ side: 'SELL', status: 'REJECTED', rejectReason: 'INSUFFICIENT_SHARES' }), 201),
    });
    renderForm({ availableShares: undefined });
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Sell' }));
    await user.clear(screen.getByLabelText('Limit price (₹)'));
    await user.type(screen.getByLabelText('Limit price (₹)'), '1500.03');
    await user.click(screen.getByRole('button', { name: 'Sell INFY' }));
    expect(screen.getByText('Must be a multiple of the tick size (0.05)')).toBeInTheDocument();

    await user.clear(screen.getByLabelText('Limit price (₹)'));
    await user.type(screen.getByLabelText('Limit price (₹)'), '1500.10');
    await user.click(screen.getByRole('button', { name: 'Sell INFY' }));

    await waitFor(() => expect(useToastStore.getState().toasts[0]?.title).toBe('Order rejected'));
    expect(useToastStore.getState().toasts[0]?.message).toMatch(/Not enough shares/);
  });

  it('shows invalid-order errors from the server in plain words', async () => {
    usePreferences.getState().set({ confirmOrders: false });
    mockFetchRoutes({
      'POST /api/v1/orders': () => new Response(JSON.stringify({ status: 422, code: 'INVALID_ORDER', detail: 'x', reason: 'QUANTITY_TOO_LARGE' }), {
        status: 422, headers: { 'Content-Type': 'application/json' },
      }),
    });
    renderForm();

    await userEvent.setup().click(screen.getByRole('button', { name: 'Buy INFY' }));

    expect(await screen.findByText('Quantity is above the maximum')).toBeInTheDocument();
  });

  it('switches to a market order without a price', async () => {
    usePreferences.getState().set({ confirmOrders: false });
    const fetchMock = mockFetchRoutes({
      'POST /api/v1/orders': json(order({ type: 'MARKET', limitPrice: undefined, quantity: 1, status: 'FILLED', filledQuantity: 1, openQuantity: 0, averagePrice: '1500.0500' }), 201),
    });
    renderForm();
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Market' }));
    expect(screen.queryByLabelText('Limit price (₹)')).not.toBeInTheDocument();
    expect(screen.getByText(/≈ ₹1,500.05/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Buy INFY' }));

    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect(JSON.parse((fetchMock.mock.calls[0]![1] as RequestInit).body as string)).toEqual({
      symbol: 'INFY', side: 'BUY', type: 'MARKET', quantity: 1,
    });
  });
});
