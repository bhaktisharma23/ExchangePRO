import { describe, expect, it, beforeEach } from 'vitest';
import { screen, within } from '@testing-library/react';
import { LeaderboardPage } from './LeaderboardPage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';

describe('LeaderboardPage', () => {
  beforeEach(() => useAuthStore.getState().setSession(authResponse()));

  it('ranks traders by return and highlights the current user', async () => {
    mockFetchRoutes({
      'GET /api/v1/leaderboard': json({
        asOf: '2026-11-29T10:00:00Z', priceSource: 'SIMULATED DATA', rankedTraders: 3,
        top: [
          { rank: 1, displayName: 'Ravi', returnPercent: '4.20', trades: 12, you: false },
          { rank: 2, displayName: 'Asha Trader', returnPercent: '1.05', trades: 3, you: true },
          { rank: 3, displayName: 'Meera', returnPercent: '-2.50', trades: 7, you: false },
        ],
        you: { rank: 2, displayName: 'Asha Trader', returnPercent: '1.05', trades: 3, you: true },
      }),
    });
    renderWithProviders(<LeaderboardPage />);

    expect(await screen.findByText(/Your rank:/)).toHaveTextContent('Your rank: #2 of 3');
    const rows = screen.getAllByRole('row').slice(1);
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByText('YOU')).toBeInTheDocument();
    expect(rows[1]).toHaveAttribute('aria-current', 'true');
    expect(within(rows[2]!).getByText('-2.50%')).toHaveClass('text-down');
    // Only public fields exist: no money amounts on the page.
    expect(screen.queryByText(/₹/)).not.toBeInTheDocument();
  });

  it('shows an empty state before anyone has traded', async () => {
    mockFetchRoutes({
      'GET /api/v1/leaderboard': json({ asOf: '2026-11-29T10:00:00Z', priceSource: 'SIMULATED DATA', rankedTraders: 0, top: [] }),
    });
    renderWithProviders(<LeaderboardPage />);
    expect(await screen.findByText('Nobody has traded yet')).toBeInTheDocument();
  });
});
