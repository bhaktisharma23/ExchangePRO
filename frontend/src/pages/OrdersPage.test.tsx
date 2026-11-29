import { describe, expect, it, beforeEach } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { OrdersPage } from './OrdersPage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';
import { useToastStore } from '@/stores/toastStore';
import type { Order } from '@/types/trading';

const open: Order = {
  orderId: 'o-1', symbol: 'TCS', side: 'BUY', type: 'LIMIT', quantity: 10, limitPrice: '3400.0000', status: 'PARTIALLY_FILLED',
  filledQuantity: 4, openQuantity: 6, cancelledQuantity: 0, averagePrice: '3399.0000', reservedAmount: '20400.0000',
  createdAt: '2026-11-29T10:00:00Z', updatedAt: '2026-11-29T10:00:00Z',
};
const page = (content: Order[]) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });
const OPEN_URL = 'GET /api/v1/orders?status=OPEN%2CPARTIALLY_FILLED&page=0&size=20';
const CLOSED_URL = 'GET /api/v1/orders?status=FILLED%2CCANCELLED%2CREJECTED&page=0&size=20';

describe('OrdersPage', () => {
  beforeEach(() => {
    useAuthStore.getState().setSession(authResponse());
    useToastStore.setState({ toasts: [] });
  });

  it('lists open orders and cancels one only after confirmation', async () => {
    const fetchMock = mockFetchRoutes({
      [OPEN_URL]: [json(page([open])), json(page([]))],
      'DELETE /api/v1/orders/o-1': json({ ...open, status: 'CANCELLED', openQuantity: 0, cancelledQuantity: 6, reservedAmount: '0.0000' }),
    });
    renderWithProviders(<OrdersPage />);
    const user = userEvent.setup();

    const row = (await screen.findByRole('link', { name: 'TCS' })).closest('tr')!;
    expect(within(row).getByText('Partial')).toBeInTheDocument();
    expect(within(row).getByText('₹20,400.00')).toBeInTheDocument();

    await user.click(within(row).getByRole('button', { name: 'Cancel BUY TCS order' }));
    const dialog = screen.getByRole('dialog', { name: 'Cancel order?' });
    expect(dialog).toHaveTextContent('BUY 6 of 10 TCS at ₹3,400.00');
    expect(fetchMock.mock.calls.some((c) => (c[1] as RequestInit)?.method === 'DELETE')).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: 'Cancel order' }));

    await waitFor(() => expect(useToastStore.getState().toasts[0]?.title).toBe('Order cancelled'));
    expect(await screen.findByText('No open orders')).toBeInTheDocument();
  });

  it('shows completed orders with reject reasons', async () => {
    mockFetchRoutes({
      [CLOSED_URL]: json(page([{ ...open, orderId: 'o-2', status: 'REJECTED', rejectReason: 'INSUFFICIENT_FUNDS', filledQuantity: 0, openQuantity: 0 }])),
    });
    renderWithProviders(<OrdersPage />, { route: '/orders?tab=history' });

    expect(await screen.findByText('Rejected')).toBeInTheDocument();
    expect(screen.getByText('Not enough available cash')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Cancel/ })).not.toBeInTheDocument();
  });

  it('shows an error with a retry button when the server is unreachable', async () => {
    mockFetchRoutes({ [OPEN_URL]: [() => Promise.reject(new TypeError('offline')), json(page([]))] });
    renderWithProviders(<OrdersPage />);

    expect(await screen.findByText(/Cannot reach the server/)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('No open orders')).toBeInTheDocument();
  });
});
