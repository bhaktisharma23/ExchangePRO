import type { Instrument, Page } from '@/types/market';
import { apiRequest } from './apiClient';

export const instrumentApi = {
  search: (query: string, size = 8, signal?: AbortSignal) =>
    apiRequest<Page<Instrument>>(`/api/v1/instruments?query=${encodeURIComponent(query)}&size=${size}`, { signal }),
  /** Explorer: full-text query, optional sector, paginated. */
  browse: (q: { query?: string; sector?: string; page?: number; size?: number }, signal?: AbortSignal) => {
    const params = new URLSearchParams();
    if (q.query) params.set('query', q.query);
    if (q.sector) params.set('sector', q.sector);
    params.set('page', String(q.page ?? 0));
    params.set('size', String(q.size ?? 20));
    return apiRequest<Page<Instrument>>(`/api/v1/instruments?${params.toString()}`, { signal });
  },
  sectors: (signal?: AbortSignal) => apiRequest<string[]>('/api/v1/instruments/sectors', { signal }),
  get: (symbol: string, signal?: AbortSignal) =>
    apiRequest<Instrument>(`/api/v1/instruments/${encodeURIComponent(symbol)}`, { signal }),
};
