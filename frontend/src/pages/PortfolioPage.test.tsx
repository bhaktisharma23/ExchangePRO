import { describe, expect, it, beforeEach } from 'vitest';
import { screen, within } from '@testing-library/react';
import { PortfolioPage } from './PortfolioPage';
import { WatchlistPage } from './WatchlistPage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes } from '@/test/fetchMock';
import { quote, simulatedSource } from '@/test/marketFixtures';
import { useAuthStore } from '@/stores/authStore';

const portfolio = {
  currency: 'INR', availableCash: '91126.2500', reservedCash: '0.0000', investedCost: '8873.7500', marketValue: '8871.5000',
  unrealizedPnl: '-2.2500', realizedPnl: '120.0000', totalEquity: '99997.7500', priceSource: simulatedSource,
  pricesAsOf: '2026-11-29T10:00:00Z',
  holdings: [{
    symbol: 'INFY', quantity: 5, reservedQuantity: 0, availableQuantity: 5, averagePrice: '1774.7500', costBasis: '8873.7500',
    lastPrice: '1774.3000', marketValue: '8871.5000', unrealizedPnl: '-2.2500', unrealizedPnlPercent: '-0.03', realizedPnl: '120.0000',
  }],
};

const performance = {
  startingCapital: '100000.0000', totalEquity: '99997.7500', returnAmount: '-2.2500', returnPercent: '0.00', realizedPnl: '120.0000',
  unrealizedPnl: '-2.2500', ordersPlaced: 8, ordersFilled: 5, ordersPartiallyFilled: 0, ordersCancelled: 2, ordersRejected: 1,
  openOrders: 0, fillRatePercent: '62.50', trades: 6, buyTrades: 4, sellTrades: 2, turnover: '25000.0000', makerSharePercent: '16.67',
  instrumentsTraded: 2, bestHolding: 'INFY', worstHolding: 'INFY', rank: 4, rankedTraders: 10,
};

describe('PortfolioPage', () => {
  beforeEach(() => useAuthStore.getState().setSession(authResponse()));

  it('shows totals and holdings with average price and P&L, labelled as simulated', async () => {
    mockFetchRoutes({ 'GET /api/v1/portfolio': json(portfolio), 'GET /api/v1/portfolio/performance': json(performance) });
    renderWithProviders(<PortfolioPage />);

    expect(await screen.findByText('₹99,997.75')).toBeInTheDocument();
    expect(await screen.findByText('#4 of 10')).toBeInTheDocument();
    expect(screen.getByText('6 (4 buy / 2 sell)')).toBeInTheDocument();
    const row = screen.getByRole('link', { name: 'INFY' }).closest('tr')!;
    expect(within(row).getByText('1,774.75')).toBeInTheDocument();
    expect(within(row).getByText('-₹2.25 (-0.03%)')).toHaveClass('text-down');
    expect(within(row).getByText('₹120.00')).toHaveClass('text-up');
    expect(screen.getAllByText('SIMULATED DATA').length).toBeGreaterThan(0);
  });

  it('has a helpful empty state', async () => {
    mockFetchRoutes({ 'GET /api/v1/portfolio': json({ ...portfolio, holdings: [] }), 'GET /api/v1/portfolio/performance': json(performance) });
    renderWithProviders(<PortfolioPage />);
    expect(await screen.findByText('You do not hold any shares yet')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the trading terminal' })).toHaveAttribute('href', '/trade/RELIANCE');
  });
});

describe('WatchlistPage', () => {
  beforeEach(() => useAuthStore.getState().setSession(authResponse()));

  it('lists watched instruments with live quotes and removes one optimistically', async () => {
    const q = quote('TCS', { lastPrice: '3473.0000' });
    mockFetchRoutes({
      'GET /api/v1/market/overview': json({ source: simulatedSource, asOf: q.timestamp, advances: 0, declines: 0, unchanged: 1, topGainers: [], topLosers: [], mostActive: [], quotes: [q] }),
      'GET /api/v1/watchlist': json([{ symbol: 'TCS', addedAt: q.timestamp }]),
      'DELETE /api/v1/watchlist/TCS': json([]),
    });
    renderWithProviders(<WatchlistPage />);

    const star = await screen.findByRole('button', { name: 'Remove TCS from watchlist' });
    expect(screen.getByText('3,473.00')).toBeInTheDocument();
    star.click();
    expect(await screen.findByText('Your watchlist is empty')).toBeInTheDocument();
  });
});
