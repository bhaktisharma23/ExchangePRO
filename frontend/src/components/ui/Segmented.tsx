interface SegmentedProps<T extends string> {
  label: string;
  value: T;
  options: { value: T; label: string; activeClass?: string }[];
  onChange: (value: T) => void;
  size?: 'sm' | 'md';
}

/** A row of mutually exclusive buttons (aria-pressed), e.g. BUY/SELL or timeframes. */
export function Segmented<T extends string>({ label, value, options, onChange, size = 'sm' }: SegmentedProps<T>) {
  const pad = size === 'md' ? 'h-8 px-3 text-[12px]' : 'h-6 px-2 text-[11px]';
  return (
    <div role="group" aria-label={label} className="flex gap-0.5 rounded-sm bg-surface-2 p-0.5">
      {options.map((o) => {
        const active = o.value === value;
        return (
          <button
            key={o.value}
            type="button"
            aria-pressed={active}
            onClick={() => onChange(o.value)}
            className={`flex-1 rounded-sm font-semibold ${pad} ${
              active ? (o.activeClass ?? 'bg-surface-3 text-fg') : 'text-fg-muted hover:text-fg'
            }`}
          >
            {o.label}
          </button>
        );
      })}
    </div>
  );
}
