import type { AssistantAnswer, AssistantTopics, TradeInsight, TradeInsightQuery } from '@/types/assistant';
import { apiRequest } from './apiClient';

/** The beginner's assistant (rule-based; no language model). */
export const assistantApi = {
  tradeInsight: (q: TradeInsightQuery, signal?: AbortSignal) => {
    const params = new URLSearchParams({
      symbol: q.symbol,
      side: q.side,
      type: q.type,
      quantity: String(q.quantity),
    });
    if (q.type === 'LIMIT' && q.limitPrice) params.set('limitPrice', q.limitPrice);
    return apiRequest<TradeInsight>(`/api/v1/assistant/trade-insight?${params.toString()}`, { signal });
  },
  ask: (request: { question?: string; topicId?: string }) =>
    apiRequest<AssistantAnswer>('/api/v1/assistant/ask', { method: 'POST', body: request }),
  topics: (signal?: AbortSignal) => apiRequest<AssistantTopics>('/api/v1/assistant/topics', { signal }),
};
