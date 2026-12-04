import { describe, expect, it, beforeEach } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AssistantChat, FormattedText } from './AssistantChat';
import { renderWithProviders } from '@/test/renderWithProviders';
import { authResponse, json, mockFetchRoutes, problem } from '@/test/fetchMock';
import { useAuthStore } from '@/stores/authStore';
import type { AssistantAnswer, AssistantTopics } from '@/types/assistant';

const topics: AssistantTopics = {
  starters: [
    { id: 'market-vs-limit', title: 'Market or limit order: which should I use?', category: 'Orders' },
    { id: 'diversification', title: 'What is diversification?', category: 'Risk' },
  ],
  all: [],
  disclaimer: 'not 100% accurate',
};

const answer = (overrides: Partial<AssistantAnswer> = {}): AssistantAnswer => ({
  kind: 'KNOWLEDGE',
  title: 'What is a limit order?',
  answer: 'A limit order says: buy at this price or lower.\n\n- Pro: you control the price.\n- Con: it may not execute.',
  related: [{ id: 'partial-fill', title: 'What is a partial fill?', category: 'Orders' }],
  disclaimer: 'This assistant is not 100% accurate and is not financial advice.',
  ...overrides,
});

function bodyOf(call: unknown[]) {
  return JSON.parse((call[1] as RequestInit).body as string);
}

describe('AssistantChat', () => {
  beforeEach(() => {
    useAuthStore.getState().setSession(authResponse());
  });

  it('opens with the disclaimer and starter topics, and answers a typed question', async () => {
    const fetchMock = mockFetchRoutes({
      'GET /api/v1/assistant/topics': json(topics),
      'POST /api/v1/assistant/ask': json(answer()),
    });
    renderWithProviders(<AssistantChat />);
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Open AI assistant' }));
    const panel = screen.getByRole('dialog', { name: 'AI assistant' });
    expect(within(panel).getByRole('note')).toHaveTextContent('Not 100% accurate and not financial advice');
    expect(await within(panel).findByRole('button', { name: 'What is diversification?' })).toBeInTheDocument();

    await user.type(within(panel).getByLabelText('Your question'), 'what is a limit order');
    await user.click(within(panel).getByRole('button', { name: 'Send question' }));

    expect(await within(panel).findByRole('heading', { name: 'What is a limit order?' })).toBeInTheDocument();
    expect(within(panel).getByText('Pro: you control the price.').tagName).toBe('LI');
    const ask = fetchMock.mock.calls.find((c) => String(c[0]) === '/api/v1/assistant/ask')!;
    expect(bodyOf(ask)).toEqual({ question: 'what is a limit order' });
    expect(within(panel).getByLabelText('Your question')).toHaveValue('');
  });

  it('asks a related topic by its id and labels market-data answers as SIMULATED', async () => {
    const fetchMock = mockFetchRoutes({
      'GET /api/v1/assistant/topics': json(topics),
      'POST /api/v1/assistant/ask': [
        json(answer({ kind: 'MARKET_DATA', title: 'Tata Consultancy Services Ltd (TCS)', symbol: 'TCS' })),
        json(answer({ title: 'What is a partial fill?', related: [] })),
      ],
    });
    renderWithProviders(<AssistantChat />);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Open AI assistant' }));
    const panel = screen.getByRole('dialog', { name: 'AI assistant' });

    await user.type(within(panel).getByLabelText('Your question'), 'tell me about TCS{Enter}');
    const first = (await within(panel).findByRole('heading', { name: 'Tata Consultancy Services Ltd (TCS)' })).closest('article')!;
    expect(within(first).getByText('SIMULATED DATA')).toBeInTheDocument();

    await user.click(within(first).getByRole('button', { name: 'What is a partial fill?' }));
    expect(await within(panel).findByRole('heading', { name: 'What is a partial fill?' })).toBeInTheDocument();
    const asks = fetchMock.mock.calls.filter((c) => String(c[0]) === '/api/v1/assistant/ask');
    expect(bodyOf(asks[1]!)).toEqual({ topicId: 'partial-fill' });
  });

  it('shows a failed request with a working "Try again"', async () => {
    mockFetchRoutes({
      'GET /api/v1/assistant/topics': json(topics),
      'POST /api/v1/assistant/ask': [problem(503, 'MARKET_DATA_UNAVAILABLE', 'Market data is not available yet'), json(answer())],
    });
    renderWithProviders(<AssistantChat />);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Open AI assistant' }));
    const panel = screen.getByRole('dialog', { name: 'AI assistant' });

    await user.type(within(panel).getByLabelText('Your question'), 'what is a limit order{Enter}');
    const alert = await within(panel).findByRole('alert');
    expect(alert).toHaveTextContent('Market data is not available yet');
    await user.click(within(alert).getByRole('button', { name: 'Try again' }));
    expect(await within(panel).findByRole('heading', { name: 'What is a limit order?' })).toBeInTheDocument();
  });

  it('does not send an empty question', async () => {
    mockFetchRoutes({ 'GET /api/v1/assistant/topics': json(topics) });
    renderWithProviders(<AssistantChat />);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Open AI assistant' }));
    expect(screen.getByRole('button', { name: 'Send question' })).toBeDisabled();
    await user.type(screen.getByLabelText('Your question'), '   ');
    expect(screen.getByRole('button', { name: 'Send question' })).toBeDisabled();
  });
});

describe('FormattedText', () => {
  it('renders paragraphs, bullet lists and numbered lists', () => {
    render(<FormattedText text={'Intro line:\n- one\n- two\n\n1. first\n2. second\n\nClosing.'} />);
    expect(screen.getByText('Intro line:').tagName).toBe('P');
    expect(screen.getAllByRole('list')).toHaveLength(2);
    expect(screen.getByText('two').closest('ul')).not.toBeNull();
    expect(screen.getByText('second').closest('ol')).not.toBeNull();
    expect(screen.getByText('Closing.').tagName).toBe('P');
  });
});
