import { QueryClient } from '@tanstack/react-query';

/**
 * The application's single TanStack Query cache. Exported so the real-time stream (outside React) can update
 * or invalidate cached data when the server pushes a change.
 */
export const queryClient = new QueryClient({
  defaultOptions: {
    queries: { staleTime: 5_000, refetchOnWindowFocus: true },
  },
});
