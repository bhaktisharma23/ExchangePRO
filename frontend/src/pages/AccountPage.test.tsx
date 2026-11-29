import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { AccountPage } from './AccountPage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes, testUser } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';

const account = {
  accountId: 'acc-1',
  currency: 'INR',
  availableBalance: '99000.0000',
  reservedBalance: '1000.0000',
  totalBalance: '100000.0000',
};

const ledgerPage = {
  content: [
    { entryId: 'e2', transactionId: 't2', type: 'ORDER_RESERVE', referenceId: 'o1', description: 'Funds reserved for BUY order', bucket: 'CASH_RESERVED', amount: '1000.0000', createdAt: '2026-11-29T10:00:01Z' },
    { entryId: 'e1', transactionId: 't2', type: 'ORDER_RESERVE', referenceId: 'o1', description: 'Funds reserved for BUY order', bucket: 'CASH_AVAILABLE', amount: '-1000.0000', createdAt: '2026-11-29T10:00:01Z' },
    { entryId: 'e0', transactionId: 't1', type: 'OPENING_BALANCE', description: 'Virtual opening balance', bucket: 'CASH_AVAILABLE', amount: '100000.0000', createdAt: '2026-11-29T09:00:00Z' },
  ],
  page: 0, size: 25, totalElements: 3, totalPages: 1,
};

describe('AccountPage', () => {
  it('shows the virtual balance from the backend in Indian format', async () => {
    useAuthStore.getState().setSession(authResponse());
    mockFetchRoutes({
      'GET /api/v1/accounts/me': json(account),
      'GET /api/v1/accounts/me/ledger?page=0&size=25': json(ledgerPage),
    });

    renderWithProviders(<AccountPage />);

    expect(await screen.findByTestId('available-balance')).toHaveTextContent('₹99,000.00');
    expect(screen.getByText('₹1,000.00', { selector: 'dd' })).toBeInTheDocument();
  });

  it('shows the account statement from the double-entry ledger', async () => {
    useAuthStore.getState().setSession(authResponse());
    mockFetchRoutes({
      'GET /api/v1/accounts/me': json(account),
      'GET /api/v1/accounts/me/ledger?page=0&size=25': json(ledgerPage),
    });

    renderWithProviders(<AccountPage />);

    const statement = await screen.findByRole('region', { name: 'Account statement' });
    expect(await within(statement).findByText('Opening balance')).toBeInTheDocument();
    expect(within(statement).getByText('-₹1,000.00')).toHaveClass('text-down');
    expect(within(statement).getByText('₹1,00,000.00')).toHaveClass('text-up');
  });

  it('does not request a trading account for administrators', async () => {
    useAuthStore.getState().setSession(authResponse({ user: { ...testUser, role: 'ADMIN' } }));
    const fetchMock = mockFetchRoutes({});

    renderWithProviders(<AccountPage />);

    expect(screen.getByText(/do not hold a trading account/)).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
