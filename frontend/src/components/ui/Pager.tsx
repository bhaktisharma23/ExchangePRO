import { ChevronLeft, ChevronRight } from 'lucide-react';

/** Previous/next paging for server-side pages (page is 0-based). Hidden when everything fits on one page. */
export function Pager({ page, totalPages, totalElements, onChange }: {
  page: number;
  totalPages: number;
  totalElements: number;
  onChange: (page: number) => void;
}) {
  if (totalPages <= 1) return null;
  const btn = 'inline-flex items-center gap-1 rounded-sm border border-line px-2 py-1 text-fg-muted hover:bg-surface-3 hover:text-fg disabled:cursor-not-allowed disabled:opacity-40';
  return (
    <nav aria-label="Pagination" className="mt-3 flex items-center justify-between text-[12px] text-fg-muted">
      <span>
        Page {page + 1} of {totalPages} · {totalElements} total
      </span>
      <span className="flex gap-1">
        <button type="button" className={btn} disabled={page === 0} onClick={() => onChange(page - 1)}>
          <ChevronLeft className="h-3.5 w-3.5" aria-hidden /> Previous
        </button>
        <button type="button" className={btn} disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>
          Next <ChevronRight className="h-3.5 w-3.5" aria-hidden />
        </button>
      </span>
    </nav>
  );
}
