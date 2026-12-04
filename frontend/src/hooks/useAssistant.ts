import { useEffect, useState } from 'react';
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { assistantApi } from '@/services/assistantApi';
import { useAuthStore } from '@/stores/authStore';
import type { TradeInsightQuery } from '@/types/assistant';

/** The value, updated only after it has stopped changing for `delayMs` (e.g. while the user types). */
export function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const id = setTimeout(() => setDebounced(value), delayMs);
    return () => clearTimeout(id);
  }, [value, delayMs]);
  return debounced;
}

/**
 * Pros and cons for an intended order. `query` is null while the order is not valid yet (nothing is fetched).
 * Kept for 15 s: prices move, so older points could describe a different market.
 */
export function useTradeInsight(query: TradeInsightQuery | null) {
  const userId = useAuthStore((s) => s.user?.id);
  return useQuery({
    queryKey: ['assistant', 'insight', userId, query],
    queryFn: ({ signal }) => assistantApi.tradeInsight(query!, signal),
    enabled: !!userId && query !== null,
    staleTime: 15_000,
    placeholderData: keepPreviousData,
    retry: 1,
  });
}

export function useAssistantTopics(enabled: boolean) {
  return useQuery({
    queryKey: ['assistant', 'topics'],
    queryFn: ({ signal }) => assistantApi.topics(signal),
    enabled,
    staleTime: Infinity,
  });
}

export function useAskAssistant() {
  return useMutation({ mutationFn: assistantApi.ask });
}
