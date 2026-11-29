import { describe, expect, it, beforeEach } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AdminPage } from './AdminPage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes, testUser } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';

const admin = { ...testUser, id: 'admin-1', email: 'admin@example.com', role: 'ADMIN' as const };
const system = {
  asOf: '2026-11-30T10:00:00Z', status: 'UP',
  components: { db: 'UP', kafka: 'UP', redis: 'UP', outbox: 'UP' },
  trading: { engineRunning: true, instruments: 43, tradingHalted: ['TCS'], openOrders: 12, outboxPending: 0, outboxOldestPendingSeconds: 0, webSocketSessions: 3 },
  activity: { users: 10, disabledUsers: 1, tradingAccounts: 9, ordersToday: 120, tradesToday: 40, turnoverToday: '250000.0000' },
  runtime: { uptimeSeconds: 7260, heapUsedMb: 300, heapMaxMb: 1024, threads: 80, processors: 8, javaVersion: '21.0.12' },
};
const recon = {
  consistent: true, checkedAt: '2026-11-30T10:00:00Z', accountsChecked: 10, positionsChecked: 20, ledgerGrandTotal: '0.0000',
  totalMoneyIssued: '1000000.0000', unbalancedTransactions: 0, problems: [],
};
const usersPage = (enabled: boolean) => ({
  content: [admin, { ...testUser, enabled }], page: 0, size: 20, totalElements: 2, totalPages: 1,
});

describe('AdminPage', () => {
  beforeEach(() => useAuthStore.getState().setSession(authResponse({ user: admin })));

  it('shows system health, trading state, activity and the reconciliation result', async () => {
    mockFetchRoutes({ 'GET /api/v1/admin/system': json(system), 'GET /api/v1/admin/ledger/reconciliation': json(recon) });
    renderWithProviders(<AdminPage />);

    expect(await screen.findByText('Orders today')).toBeInTheDocument();
    expect(screen.getByText('₹2,50,000.00')).toBeInTheDocument();
    const engine = screen.getByRole('region', { name: 'Trading engine' });
    expect(within(engine).getByText('TCS')).toBeInTheDocument();
    expect(await screen.findByText(/Consistent: balances, ledger/)).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Components' })).toHaveTextContent('kafkaUP');
  });

  it('disables a user only after confirmation and never offers to disable yourself', async () => {
    const fetchMock = mockFetchRoutes({
      'GET /api/v1/admin/users?page=0&size=20': [json(usersPage(true)), json(usersPage(false))],
      [`PATCH /api/v1/admin/users/${testUser.id}`]: json({ ...testUser, enabled: false }),
    });
    renderWithProviders(<AdminPage />, { route: '/admin?tab=users' });
    const user = userEvent.setup();

    const myRow = (await screen.findByText('admin@example.com')).closest('tr')!;
    expect(within(myRow).queryByRole('button')).not.toBeInTheDocument();
    const row = screen.getByText(testUser.email).closest('tr')!;
    await user.click(within(row).getByRole('button', { name: 'Disable' }));

    const dialog = screen.getByRole('dialog', { name: 'Disable user?' });
    expect(dialog).toHaveTextContent('signed out on every device');
    expect(fetchMock.mock.calls.some((c) => (c[1] as RequestInit)?.method === 'PATCH')).toBe(false);
    await user.click(within(dialog).getByRole('button', { name: 'Disable' }));

    await waitFor(() => {
      const patch = fetchMock.mock.calls.find((c) => (c[1] as RequestInit)?.method === 'PATCH');
      expect(JSON.parse((patch![1] as RequestInit).body as string)).toEqual({ enabled: false });
    });
    expect(await screen.findByText('Disabled')).toBeInTheDocument();
  });
});
