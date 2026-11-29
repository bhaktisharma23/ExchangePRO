import { describe, expect, it, vi, beforeEach } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { TradePage } from './TradePage';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes } from '@/test/fetchMock';
import { quote, simulatedSource } from '@/test/marketFixtures';
import { useAuthStore } from '@/stores/authStore';

// The chart library draws on <canvas>, which jsdom does not implement.
vi.mock('@/charts/CandlestickChart', () => ({
  CandlestickChart: ({ candles }: { candles: unknown[] }) => <div data-testid="chart">{candles.length} candles</div>,
}));

const empty = { content: [], page: 0, size: 50, totalElements: 0, totalPages: 0 };
const instrument = { symbol: 'M&M', name: 'Mahindra & Mahindra Ltd', exchange: 'NSE', sector: 'Automobile', currency: 'INR', tickSize: '0.0500', lotSize: 1 };
const q = quote('M&M', { lastPrice: '3600.0000', change: '36.0000', changePercent: '1.01' });

function routes(overrides: Record<string, ReturnType<typeof json>> = {}) {
  return {
    'GET /api/v1/market/overview': json({ source: simulatedSource, asOf: q.timestamp, advances: 1, declines: 0, unchanged: 0, topGainers: [], topLosers: [], mostActive: [], quotes: [q] }),
    'GET /api/v1/instruments/M%26M': json(instrument),
    'GET /api/v1/market/candles/M%26M?timeframe=5m&limit=300': json({ symbol: 'M&M', timeframe: '5m', source: simulatedSource, candles: [{ openTime: q.timestamp, open: '1', high: '2', low: '1', close: '2', volume: 1 }] }),
    'GET /api/v1/market/orderbook/M%26M?depth=10': json({
      symbol: 'M&M', sequence: 7, bestBid: '3599.9000', bestAsk: '3600.1000', spread: '0.2000',
      bids: [{ price: '3599.9000', quantity: 40, orders: 2 }], asks: [{ price: '3600.1000', quantity: 25, orders: 1 }, { price: '3601.0000', quantity: 50, orders: 1 }],
      asOf: q.timestamp,
    }),
    'GET /api/v1/market/trades/M%26M?limit=30': json([{ tradeId: 't1', symbol: 'M&M', price: '3600.0500', quantity: 3, takerSide: 'BUY', executedAt: q.timestamp }]),
    'GET /api/v1/accounts/me': json({ accountId: 'a', currency: 'INR', availableBalance: '100000.0000', reservedBalance: '0.0000', totalBalance: '100000.0000' }),
    'GET /api/v1/portfolio': json({ currency: 'INR', availableCash: '100000.0000', reservedCash: '0.0000', investedCost: '0.0000', marketValue: '0.0000', unrealizedPnl: '0.0000', realizedPnl: '0.0000', totalEquity: '100000.0000', priceSource: simulatedSource, holdings: [] }),
    'GET /api/v1/orders?status=OPEN%2CPARTIALLY_FILLED&size=50': json(empty),
    'GET /api/v1/watchlist': json([{ symbol: 'M&M', addedAt: q.timestamp }]),
    ...overrides,
  };
}

function renderAt(path: string) {
  return renderWithProviders(
    <Routes><Route path="/trade/:symbol" element={<TradePage />} /></Routes>,
    { route: path },
  );
}

describe('TradePage', () => {
  beforeEach(() => useAuthStore.getState().setSession(authResponse()));

  it('shows price, chart, order book, recent trades, funds and the watchlist from the backend', async () => {
    mockFetchRoutes(routes());
    renderAt('/trade/M%26M');

    await waitFor(() => expect(screen.getByTestId('last-price')).toHaveTextContent('₹3,600.00'));
    expect(screen.getAllByText('SIMULATED DATA').length).toBeGreaterThan(0);
    expect(await screen.findByText('1 candles')).toBeInTheDocument();

    const book = await screen.findByRole('table', { name: 'Order book M&M' });
    expect(within(book).getByText('3,599.90')).toBeInTheDocument();
    expect(within(book).getByText('3,601.00')).toBeInTheDocument();
    expect(screen.getByText('Spread 0.20')).toBeInTheDocument();

    const trades = await screen.findByRole('table', { name: 'Recent trades M&M' });
    expect(within(trades).getByText('3,600.05')).toHaveClass('text-up');

    const funds = screen.getByRole('region', { name: 'Funds' });
    expect(await within(funds).findByText('₹1,00,000.00')).toBeInTheDocument();
    expect(await screen.findByText('No open orders')).toBeInTheDocument();
    const watchlist = screen.getByRole('region', { name: 'Watchlist' });
    expect(within(watchlist).getByRole('link', { name: /M&M/ })).toHaveAttribute('href', '/trade/M%26M');
    // The header star shows the instrument is watched.
    expect(screen.getByRole('button', { name: 'Remove M&M from watchlist', pressed: true })).toBeInTheDocument();
  });

  it('clicking an order-book level puts its price into the order ticket', async () => {
    mockFetchRoutes(routes());
    renderAt('/trade/M%26M');
    const user = userEvent.setup();

    await screen.findByRole('table', { name: 'Order book M&M' });
    await user.click(screen.getByRole('button', { name: 'Market' }));
    await user.click(screen.getByRole('button', { name: /^Ask 3,601.00/ }));

    expect(screen.getByLabelText('Limit price (₹)')).toHaveValue('3601.00');
    expect(screen.getByRole('button', { name: 'Limit' })).toHaveAttribute('aria-pressed', 'true');
  });

  it('says so when the book is empty', async () => {
    mockFetchRoutes(routes({
      'GET /api/v1/market/orderbook/M%26M?depth=10': json({ symbol: 'M&M', sequence: 0, bids: [], asks: [], asOf: q.timestamp }),
      'GET /api/v1/market/trades/M%26M?limit=30': json([]),
    }));
    renderAt('/trade/M%26M');

    expect(await screen.findByText('No orders in the book yet.')).toBeInTheDocument();
    expect(await screen.findByText('No trades yet')).toBeInTheDocument();
  });
});
