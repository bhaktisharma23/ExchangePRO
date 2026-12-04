import type { MarketDataSource } from './market';
import type { OrderSide, OrderType } from './trading';

/** One consideration for or against an order. */
export interface InsightPoint {
  code: string;
  title: string;
  detail: string;
}

/** Descriptive statistics of past SIMULATED daily prices (decimal strings; null when history is too short). */
export interface PriceStatistics {
  days: number;
  lastPrice: string;
  change30dPercent: string | null;
  change90dPercent: string | null;
  change365dPercent: string | null;
  sma20: string | null;
  sma50: string | null;
  vsSma50Percent: string | null;
  volatilityPercent: string | null;
  maxDrawdownPercent: string;
  high52w: string;
  low52w: string;
  rangePositionPercent: string;
  upDays30Percent: string | null;
}

export interface TradeInsight {
  symbol: string;
  side: OrderSide;
  type: OrderType;
  quantity: number;
  price: string;
  orderValue: string;
  pros: InsightPoint[];
  cons: InsightPoint[];
  statistics: PriceStatistics;
  basis: string;
  source: MarketDataSource;
  asOf: string;
  disclaimer: string;
}

export interface TradeInsightQuery {
  symbol: string;
  side: OrderSide;
  type: OrderType;
  quantity: number;
  limitPrice?: string;
}

export type AnswerKind = 'KNOWLEDGE' | 'MARKET_DATA' | 'GUIDANCE' | 'NOT_FOUND';

export interface TopicRef {
  id: string;
  title: string;
  category: string;
}

export interface AssistantAnswer {
  kind: AnswerKind;
  title: string;
  /** Plain text: paragraphs separated by blank lines, list items start with "- " or "1. ". */
  answer: string;
  related: TopicRef[];
  symbol?: string | null;
  source?: MarketDataSource | null;
  disclaimer: string;
}

export interface AssistantTopics {
  starters: TopicRef[];
  all: TopicRef[];
  disclaimer: string;
}
