/** Mirrors of the backend trading DTOs. All money values are decimal STRINGS (see utils/decimal). */

export type OrderSide = 'BUY' | 'SELL';
export type OrderType = 'MARKET' | 'LIMIT';
export type OrderStatus = 'OPEN' | 'PARTIALLY_FILLED' | 'FILLED' | 'CANCELLED' | 'REJECTED';

export const OPEN_STATUSES: OrderStatus[] = ['OPEN', 'PARTIALLY_FILLED'];
export const CLOSED_STATUSES: OrderStatus[] = ['FILLED', 'CANCELLED', 'REJECTED'];

export interface PlaceOrderRequest {
  symbol: string;
  side: OrderSide;
  type: OrderType;
  quantity: number;
  limitPrice?: string;
}

/** Mirrors com.exchangepro.trading.OrderResponse. */
export interface Order {
  orderId: string;
  symbol: string;
  side: OrderSide;
  type: OrderType;
  quantity: number;
  limitPrice?: string;
  status: OrderStatus;
  filledQuantity: number;
  openQuantity: number;
  cancelledQuantity: number;
  averagePrice?: string;
  reservedAmount: string;
  rejectReason?: string;
  createdAt: string;
  updatedAt: string;
}

/** Mirrors com.exchangepro.trade.TradeResponse (the user's own execution). */
export interface UserTrade {
  tradeId: string;
  orderId: string;
  symbol: string;
  side: OrderSide;
  price: string;
  quantity: number;
  value: string;
  liquidity: 'MAKER' | 'TAKER';
  executedAt: string;
}

/** Mirrors com.exchangepro.trade.PublicTradeResponse (anonymous "time and sales"). */
export interface PublicTrade {
  tradeId: string;
  symbol: string;
  price: string;
  quantity: number;
  takerSide: OrderSide;
  executedAt: string;
}

export interface BookLevel {
  price: string;
  quantity: number;
  orders: number;
}

export interface OrderBook {
  symbol: string;
  sequence: number;
  bestBid?: string;
  bestAsk?: string;
  spread?: string;
  bids: BookLevel[];
  asks: BookLevel[];
  asOf: string;
}

export interface Holding {
  symbol: string;
  quantity: number;
  reservedQuantity: number;
  availableQuantity: number;
  averagePrice?: string;
  costBasis: string;
  lastPrice?: string;
  marketValue?: string;
  unrealizedPnl?: string;
  unrealizedPnlPercent?: string;
  realizedPnl: string;
}

export interface Portfolio {
  currency: 'INR';
  availableCash: string;
  reservedCash: string;
  investedCost: string;
  marketValue?: string;
  unrealizedPnl?: string;
  realizedPnl: string;
  totalEquity?: string;
  priceSource: { mode: string; provider: string; label: string; realTime: boolean };
  pricesAsOf?: string;
  holdings: Holding[];
}

export interface WatchlistItem {
  symbol: string;
  addedAt: string;
}

export interface AppNotification {
  id: string;
  type: 'ORDER_FILLED' | 'ORDER_PARTIALLY_FILLED' | 'ORDER_CANCELLED' | 'ORDER_REJECTED';
  title: string;
  message: string;
  orderId?: string;
  symbol?: string;
  createdAt: string;
  read: boolean;
}

export interface LedgerEntry {
  entryId: string;
  transactionId: string;
  type: 'OPENING_BALANCE' | 'ORDER_RESERVE' | 'ORDER_RELEASE' | 'TRADE_SETTLEMENT';
  referenceId?: string;
  description: string;
  bucket: 'CASH_AVAILABLE' | 'CASH_RESERVED' | 'SYSTEM_FUNDING';
  amount: string;
  createdAt: string;
}

/** Why an order was rejected, in plain words. */
export const REJECT_REASONS: Record<string, string> = {
  INSUFFICIENT_FUNDS: 'Not enough available cash',
  INSUFFICIENT_SHARES: 'Not enough shares available to sell',
  NO_LIQUIDITY: 'No orders on the other side to trade with',
  PRICE_NOT_ON_TICK: 'Price is not a multiple of the tick size',
  QUANTITY_NOT_LOT_MULTIPLE: 'Quantity is not a multiple of the lot size',
  QUANTITY_TOO_LARGE: 'Quantity is above the maximum',
  PRICE_TOO_HIGH: 'Price is above the maximum',
  PRICE_REQUIRED: 'A limit order needs a price',
  PRICE_NOT_ALLOWED: 'A market order cannot have a price',
  INVALID_PRICE: 'Price must be positive',
  INVALID_QUANTITY: 'Quantity must be positive',
};

export function describeRejectReason(reason: string | undefined): string {
  if (!reason) return 'Rejected';
  return REJECT_REASONS[reason] ?? reason.toLowerCase().replaceAll('_', ' ');
}

/** Public leaderboard row: never cash, holdings or orders of other users. */
export interface LeaderboardEntry {
  rank: number;
  displayName: string;
  returnPercent: string;
  trades: number;
  you: boolean;
}

export interface Leaderboard {
  asOf: string;
  priceSource: string;
  rankedTraders: number;
  top: LeaderboardEntry[];
  you?: LeaderboardEntry;
}

/** The current user's own statistics. */
export interface Performance {
  startingCapital: string;
  totalEquity: string;
  returnAmount: string;
  returnPercent: string;
  realizedPnl: string;
  unrealizedPnl?: string;
  ordersPlaced: number;
  ordersFilled: number;
  ordersPartiallyFilled: number;
  ordersCancelled: number;
  ordersRejected: number;
  openOrders: number;
  fillRatePercent: string;
  trades: number;
  buyTrades: number;
  sellTrades: number;
  turnover: string;
  makerSharePercent: string;
  instrumentsTraded: number;
  bestHolding?: string;
  worstHolding?: string;
  rank?: number;
  rankedTraders: number;
}
