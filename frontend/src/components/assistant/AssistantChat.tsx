import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Info, Send, Sparkles, X } from 'lucide-react';
import { useAskAssistant, useAssistantTopics } from '@/hooks/useAssistant';
import { describeError } from '@/utils/apiErrors';
import type { AssistantAnswer, TopicRef } from '@/types/assistant';

type Message =
  | { id: number; role: 'user'; text: string }
  | { id: number; role: 'assistant'; answer: AssistantAnswer }
  | { id: number; role: 'error'; text: string; retry: { question?: string; topicId?: string } };

/** Omit applied to each member of a union separately (plain Omit would merge the members). */
type NewMessage = Message extends infer M ? (M extends Message ? Omit<M, 'id'> : never) : never;

const MAX_LENGTH = 500;
const DISCLAIMER =
  'Not 100% accurate and not financial advice. Answers come from a built-in beginner guide and SIMULATED prices.';

/**
 * Floating "Ask AI" assistant for signed-in users. It answers from the server's hand-written guide and from
 * SIMULATED market data (no language model), and says so when it does not know. The conversation lives only in
 * this browser tab.
 */
export function AssistantChat() {
  const [open, setOpen] = useState(false);
  const [input, setInput] = useState('');
  const [messages, setMessages] = useState<Message[]>([]);
  const nextId = useRef(1);
  const listRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const topics = useAssistantTopics(open);
  const ask = useAskAssistant();

  useEffect(() => {
    const list = listRef.current;
    if (list && typeof list.scrollTo === 'function') list.scrollTo({ top: list.scrollHeight });
  }, [messages, ask.isPending]);

  useEffect(() => {
    if (open) inputRef.current?.focus();
  }, [open]);

  function push(message: NewMessage) {
    const id = nextId.current++;
    setMessages((m) => [...m, { ...message, id }]);
  }

  function send(request: { question?: string; topicId?: string }, shownText: string) {
    if (ask.isPending) return;
    push({ role: 'user', text: shownText });
    ask.mutate(request, {
      onSuccess: (answer) => push({ role: 'assistant', answer }),
      onError: (error) => push({ role: 'error', text: describeError(error), retry: request }),
    });
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const question = input.trim();
    if (!question) return;
    setInput('');
    send({ question }, question);
  }

  const askTopic = (t: TopicRef) => send({ topicId: t.id }, t.title);

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen((o) => !o)}
        aria-expanded={open}
        aria-controls="assistant-panel"
        aria-label={open ? 'Close AI assistant' : 'Open AI assistant'}
        className="fixed bottom-3 left-3 z-40 inline-flex items-center gap-1.5 rounded-full bg-accent px-3.5 py-2 text-[13px] font-semibold text-white shadow-lg hover:bg-accent/90"
      >
        {open ? <X className="h-4 w-4" aria-hidden /> : <Sparkles className="h-4 w-4" aria-hidden />}
        {open ? 'Close' : 'Ask AI'}
      </button>

      {open && (
        <section
          id="assistant-panel"
          role="dialog"
          aria-label="AI assistant"
          className="fixed bottom-14 left-3 z-40 flex h-[min(580px,calc(100vh-80px))] w-[min(400px,calc(100vw-24px))] flex-col rounded-sm border border-line bg-surface shadow-lg"
        >
          <header className="flex items-start gap-2 border-b border-line px-3 py-2">
            <Sparkles className="mt-0.5 h-4 w-4 text-accent" aria-hidden />
            <div className="flex-1">
              <h2 className="text-[13px] font-semibold">AI Assistant</h2>
              <p className="text-[11px] text-fg-muted">Beginner's stock-market guide · rule-based, no language model</p>
            </div>
            <button
              type="button"
              onClick={() => setOpen(false)}
              aria-label="Close assistant"
              className="rounded-sm p-1 text-fg-muted hover:bg-surface-3 hover:text-fg"
            >
              <X className="h-4 w-4" aria-hidden />
            </button>
          </header>

          <p role="note" className="flex gap-1.5 border-b border-warn/40 bg-warn/10 px-3 py-1.5 text-[11px] text-fg">
            <Info className="mt-px h-3.5 w-3.5 shrink-0 text-warn" aria-hidden />
            {DISCLAIMER}
          </p>

          <div ref={listRef} aria-live="polite" className="flex-1 space-y-3 overflow-y-auto px-3 py-3">
            {messages.length === 0 && (
              <div className="space-y-2">
                <p className="text-fg-muted">
                  Ask me about investing basics, order types, risk, or a share (for example "tell me about TCS"). For a
                  specific order, use "Pros &amp; cons" in the order ticket.
                </p>
                {topics.data && <TopicChips topics={topics.data.starters} onPick={askTopic} disabled={ask.isPending} />}
              </div>
            )}
            {messages.map((m) =>
              m.role === 'user' ? (
                <div key={m.id} className="ml-8 rounded-sm bg-accent/10 px-2.5 py-1.5 text-fg">
                  {m.text}
                </div>
              ) : m.role === 'error' ? (
                <div key={m.id} role="alert" className="mr-8 rounded-sm border border-down/40 px-2.5 py-1.5 text-down">
                  {m.text}{' '}
                  <button
                    type="button"
                    className="underline"
                    onClick={() => send(m.retry, m.retry.question ?? 'Try again')}
                  >
                    Try again
                  </button>
                </div>
              ) : (
                <AnswerBubble key={m.id} answer={m.answer} onPick={askTopic} disabled={ask.isPending} />
              ),
            )}
            {ask.isPending && (
              <p role="status" className="mr-8 animate-pulse text-fg-muted">
                Looking it up…
              </p>
            )}
          </div>

          <form onSubmit={onSubmit} className="flex gap-2 border-t border-line p-2">
            <label htmlFor="assistant-question" className="sr-only">
              Your question
            </label>
            <input
              id="assistant-question"
              ref={inputRef}
              value={input}
              maxLength={MAX_LENGTH}
              onChange={(e) => setInput(e.target.value)}
              placeholder="Ask about the stock market…"
              autoComplete="off"
              className="h-9 flex-1 rounded-sm border border-line bg-surface-2 px-2.5 text-fg outline-none focus:border-accent"
            />
            <button
              type="submit"
              disabled={!input.trim() || ask.isPending}
              aria-label="Send question"
              className="inline-flex h-9 w-9 items-center justify-center rounded-sm bg-accent text-white hover:bg-accent/90 disabled:cursor-not-allowed disabled:opacity-50"
            >
              <Send className="h-4 w-4" aria-hidden />
            </button>
          </form>
        </section>
      )}
    </>
  );
}

const kindLabel: Record<AssistantAnswer['kind'], string | null> = {
  KNOWLEDGE: null,
  MARKET_DATA: 'SIMULATED DATA',
  GUIDANCE: 'No predictions',
  NOT_FOUND: null,
};

function AnswerBubble({ answer, onPick, disabled }: { answer: AssistantAnswer; onPick: (t: TopicRef) => void; disabled: boolean }) {
  const label = kindLabel[answer.kind];
  return (
    <article className="mr-4 space-y-2 rounded-sm border border-line bg-surface-2 px-2.5 py-2">
      <header className="flex flex-wrap items-center gap-1.5">
        <h3 className="font-semibold text-fg">{answer.title}</h3>
        {label && (
          <span className="rounded-sm border border-warn/40 bg-warn/10 px-1 py-px text-[10px] font-bold tracking-wider text-warn">
            {label}
          </span>
        )}
      </header>
      <FormattedText text={answer.answer} />
      {answer.related.length > 0 && (
        <div className="space-y-1">
          <p className="text-[11px] text-fg-muted">Related:</p>
          <TopicChips topics={answer.related} onPick={onPick} disabled={disabled} />
        </div>
      )}
    </article>
  );
}

function TopicChips({ topics, onPick, disabled }: { topics: TopicRef[]; onPick: (t: TopicRef) => void; disabled: boolean }) {
  return (
    <div className="flex flex-wrap gap-1">
      {topics.map((t) => (
        <button
          key={t.id}
          type="button"
          disabled={disabled}
          onClick={() => onPick(t)}
          className="rounded-full border border-accent/40 px-2 py-0.5 text-[11px] text-accent hover:bg-accent/10 disabled:opacity-50"
        >
          {t.title}
        </button>
      ))}
    </div>
  );
}

/** Renders the server's plain text: blank-line paragraphs, "- " bullet lists and "1. " numbered lists. */
export function FormattedText({ text }: { text: string }) {
  const blocks: ReactNode[] = [];
  text.split(/\n\s*\n/).forEach((block, b) => {
    let list: { ordered: boolean; items: string[] } | null = null;
    const flush = (key: string) => {
      if (!list) return;
      const items = list.items.map((item, i) => <li key={i}>{item}</li>);
      blocks.push(
        list.ordered ? (
          <ol key={key} className="list-decimal space-y-0.5 pl-5">{items}</ol>
        ) : (
          <ul key={key} className="list-disc space-y-0.5 pl-5">{items}</ul>
        ),
      );
      list = null;
    };
    block.split('\n').forEach((line, l) => {
      const bullet = /^\s*-\s+(.*)$/.exec(line);
      const numbered = /^\s*\d+\.\s+(.*)$/.exec(line);
      const item = bullet?.[1] ?? numbered?.[1];
      if (item !== undefined) {
        const ordered = !bullet;
        if (list && list.ordered !== ordered) flush(`${b}-${l}-l`);
        list ??= { ordered, items: [] };
        list.items.push(item);
      } else if (line.trim()) {
        flush(`${b}-${l}-l`);
        blocks.push(<p key={`${b}-${l}`}>{line}</p>);
      }
    });
    flush(`${b}-end`);
  });
  return <div className="space-y-1.5 text-[12.5px] leading-relaxed text-fg">{blocks}</div>;
}
