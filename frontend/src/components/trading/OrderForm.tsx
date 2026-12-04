import { useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Segmented } from '@/components/ui/Segmented';
import { TextField } from '@/components/ui/TextField';
import { Button } from '@/components/ui/Button';
import { FormAlert } from '@/components/ui/FormAlert';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';
import { usePlaceOrder } from '@/hooks/useTrading';
import { usePreferences } from '@/stores/preferencesStore';
import { toast } from '@/stores/toastStore';
import { ApiError } from '@/services/apiClient';
import { checkOrder } from '@/utils/orderForm';
import { floorToTick } from '@/utils/decimal';
import { formatInr, formatPrice } from '@/utils/format';
import { describeError } from '@/utils/apiErrors';
import { describeRejectReason, type Order, type OrderSide, type OrderType, type PlaceOrderRequest } from '@/types/trading';
import type { TradeInsightQuery } from '@/types/assistant';
import { TradeInsightPanel } from '@/components/assistant/TradeInsightPanel';
import { Sparkles } from 'lucide-react';

interface OrderFormProps {
  symbol: string;
  tickSize: string;
  lotSize: number;
  bestBid?: string;
  bestAsk?: string;
  lastPrice?: string;
  availableCash?: string;
  availableShares?: number;
  /** A price picked elsewhere (e.g. clicking an order-book level); switches to LIMIT with that price. */
  pickedPrice?: { price: string; at: number };
}

function newKey() {
  return crypto.randomUUID();
}

/**
 * Buy/sell ticket. Validates exactly, confirms (optional), and places the order idempotently.
 * Render it with key={symbol}: a new instrument gets a fresh ticket.
 */
export function OrderForm(props: OrderFormProps) {
  const { symbol, tickSize, lotSize, bestBid, bestAsk, lastPrice, availableCash, availableShares, pickedPrice } = props;
  const defaultType = usePreferences((s) => s.defaultOrderType);
  const confirmOrders = usePreferences((s) => s.confirmOrders);
  const [side, setSide] = useState<OrderSide>('BUY');
  const [type, setType] = useState<OrderType>(defaultType);
  const [quantity, setQuantity] = useState(String(lotSize));
  // null = follow the suggested price (best ask for a buy, best bid for a sell) until the user types one.
  const [priceInput, setPriceInput] = useState<string | null>(null);
  const [pickedAt, setPickedAt] = useState<number>();
  const [touched, setTouched] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [showInsight, setShowInsight] = useState(false);
  const idempotencyKey = useRef(newKey());
  const place = usePlaceOrder();

  // A price clicked in the order book: adopt it once (state adjusted during render, no effect needed).
  if (pickedPrice && pickedPrice.at !== pickedAt) {
    setPickedAt(pickedPrice.at);
    setType('LIMIT');
    setPriceInput(floorToTick(pickedPrice.price, tickSize));
  }
  const suggested = side === 'BUY' ? (bestAsk ?? lastPrice) : (bestBid ?? lastPrice);
  const limitPrice = priceInput ?? (suggested ? floorToTick(suggested, tickSize) : '');

  const check = useMemo(
    () =>
      checkOrder(
        { side, type, quantity, limitPrice },
        { tickSize, lotSize, referencePrice: side === 'BUY' ? bestAsk : bestBid, availableCash, availableShares },
      ),
    [side, type, quantity, limitPrice, tickSize, lotSize, bestAsk, bestBid, availableCash, availableShares],
  );

  // The assistant needs a well-formed order; it still runs when cash or shares are short (it explains that too).
  const wellFormed = Object.keys(check.errors).length === 0;
  const trimmedPrice = limitPrice.trim();
  const insightQuery = useMemo<TradeInsightQuery | null>(
    () =>
      wellFormed
        ? { symbol, side, type, quantity: Number(quantity), ...(type === 'LIMIT' ? { limitPrice: trimmedPrice } : {}) }
        : null,
    [wellFormed, symbol, side, type, quantity, trimmedPrice],
  );

  const request: PlaceOrderRequest = {
    symbol,
    side,
    type,
    quantity: Number(quantity),
    ...(type === 'LIMIT' ? { limitPrice: limitPrice.trim() } : {}),
  };

  function submit() {
    place.mutate(
      { request, idempotencyKey: idempotencyKey.current },
      {
        onSuccess: (order) => {
          setConfirming(false);
          setShowInsight(false);
          idempotencyKey.current = newKey(); // the next order is a different order
          announce(order);
        },
        onError: (error) => {
          setConfirming(false);
          setShowInsight(false);
          // Definitive refusals start a new attempt; an unknown outcome keeps the key so "retry" is safe.
          if (!(error instanceof ApiError) || !(error.isNetworkError || error.code === 'TRADING_UNAVAILABLE')) {
            idempotencyKey.current = newKey();
          }
        },
      },
    );
  }

  /** Pros & cons on request, from where the order can also be placed. The price is pinned like on submit. */
  function openInsight() {
    if (type === 'LIMIT' && priceInput === null && limitPrice) setPriceInput(limitPrice);
    setShowInsight(true);
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    setTouched(true);
    if (!check.valid) return;
    // Pin the price: what the user confirms is exactly what is sent, even if the market moves meanwhile.
    if (type === 'LIMIT' && priceInput === null) setPriceInput(limitPrice);
    if (confirmOrders) setConfirming(true);
    else submit();
  }

  const buy = side === 'BUY';
  const showErrors = touched || quantity !== String(lotSize);

  return (
    <form noValidate onSubmit={onSubmit} aria-label={`Order ticket ${symbol}`} className="space-y-3">
      <Segmented
        label="Side"
        size="md"
        value={side}
        onChange={(s) => {
          setSide(s);
          setPriceInput(null);
          place.reset();
        }}
        options={[
          { value: 'BUY', label: 'Buy', activeClass: 'bg-up text-white' },
          { value: 'SELL', label: 'Sell', activeClass: 'bg-down text-white' },
        ]}
      />
      <Segmented
        label="Order type"
        value={type}
        onChange={setType}
        options={[
          { value: 'LIMIT', label: 'Limit' },
          { value: 'MARKET', label: 'Market' },
        ]}
      />

      <TextField
        label="Quantity"
        inputMode="numeric"
        value={quantity}
        onChange={(e) => setQuantity(e.target.value)}
        error={showErrors ? check.errors.quantity : undefined}
        hint={lotSize > 1 ? `Lot size ${lotSize}` : undefined}
      />
      {type === 'LIMIT' ? (
        <TextField
          label="Limit price (₹)"
          inputMode="decimal"
          value={limitPrice}
          onChange={(e) => setPriceInput(e.target.value)}
          error={showErrors ? check.errors.limitPrice : undefined}
          hint={`Tick ${formatPrice(tickSize)}`}
        />
      ) : (
        <p className="rounded-sm border border-line bg-surface-2 px-2.5 py-2 text-fg-muted">
          Executes immediately at the best available prices. Any unfilled part is cancelled.
        </p>
      )}

      <dl className="space-y-1 border-t border-line pt-2 text-[12px]">
        <Row label={type === 'MARKET' ? 'Estimated value' : 'Order value'}>
          {check.estimatedValue ? `${type === 'MARKET' ? '≈ ' : ''}${formatInr(check.estimatedValue)}` : '—'}
        </Row>
        {buy ? (
          <Row label="Available cash">{formatInr(availableCash)}</Row>
        ) : (
          <Row label="Shares available">{availableShares ?? '—'}</Row>
        )}
      </dl>

      {check.note && <p className="text-[12px] text-fg-muted">{check.note}</p>}
      {(touched || check.blocking) && check.blocking && <FormAlert message={check.blocking} />}
      {place.isError && <FormAlert message={orderErrorMessage(place.error)} />}

      <Button
        type="submit"
        loading={place.isPending && !confirming}
        disabled={!check.valid && touched}
        className={`w-full ${buy ? '!bg-up !text-white hover:!bg-up/90' : '!bg-down hover:!bg-down/90'}`}
      >
        {buy ? 'Buy' : 'Sell'} {symbol}
      </Button>
      <Button type="button" variant="secondary" onClick={openInsight} className="w-full">
        <Sparkles className="h-3.5 w-3.5 text-accent" aria-hidden /> Pros &amp; cons (AI Assistant)
      </Button>

      <ConfirmDialog
        open={confirming}
        title={`Confirm ${buy ? 'buy' : 'sell'} order`}
        confirmLabel={`${buy ? 'Buy' : 'Sell'} ${request.quantity} ${symbol}`}
        tone={buy ? 'buy' : 'sell'}
        busy={place.isPending}
        size="lg"
        onConfirm={submit}
        onCancel={() => setConfirming(false)}
      >
        <dl className="space-y-1">
          <Row label="Instrument">{symbol}</Row>
          <Row label="Side">{side}</Row>
          <Row label="Type">{type}</Row>
          <Row label="Quantity">{request.quantity}</Row>
          {type === 'LIMIT' && <Row label="Limit price">₹{formatPrice(request.limitPrice)}</Row>}
          <Row label={type === 'MARKET' ? 'Estimated value' : 'Order value'}>
            {check.estimatedValue ? formatInr(check.estimatedValue) : '—'}
          </Row>
        </dl>
        <p className="mt-3 text-[11px]">Simulated trading with virtual funds.</p>
        <div className="mt-3 border-t border-line pt-3">
          <TradeInsightPanel query={insightQuery} />
        </div>
      </ConfirmDialog>

      <ConfirmDialog
        open={showInsight && !confirming}
        title={`Pros & cons: ${buy ? 'buy' : 'sell'} ${request.quantity || ''} ${symbol}`}
        confirmLabel={`${buy ? 'Buy' : 'Sell'} ${request.quantity || ''} ${symbol}`}
        cancelLabel="Close"
        tone={buy ? 'buy' : 'sell'}
        busy={place.isPending}
        confirmDisabled={!check.valid}
        size="lg"
        onConfirm={submit}
        onCancel={() => setShowInsight(false)}
      >
        <TradeInsightPanel query={insightQuery} />
        {check.blocking && <p className="mt-2 text-[12px] text-down">{check.blocking}</p>}
      </ConfirmDialog>
    </form>
  );
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-fg-muted">{label}</dt>
      <dd className="num font-mono text-fg">{children}</dd>
    </div>
  );
}

function orderErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === 'INVALID_ORDER') return describeRejectReason(error.reason);
    if (error.code === 'RATE_LIMITED') return 'Too many orders in a short time. Please wait a moment.';
    if (error.isNetworkError || error.code === 'TRADING_UNAVAILABLE') {
      return `${describeError(error)} Submitting again is safe: the order will not be placed twice.`;
    }
  }
  return describeError(error);
}

function announce(order: Order) {
  const what = `${order.side === 'BUY' ? 'Buy' : 'Sell'} ${order.quantity} ${order.symbol}`;
  switch (order.status) {
    case 'FILLED':
      toast.success('Order filled', `${what} at an average of ₹${formatPrice(order.averagePrice)}`);
      break;
    case 'PARTIALLY_FILLED':
      toast.success('Order partially filled', `${what}: ${order.filledQuantity} filled, ${order.openQuantity} open`);
      break;
    case 'OPEN':
      toast.info('Order placed', `${what} is waiting in the order book`);
      break;
    case 'CANCELLED':
      toast.info('Order partly executed', `${what}: ${order.filledQuantity} filled, rest cancelled (not enough liquidity)`);
      break;
    case 'REJECTED':
      toast.error('Order rejected', `${what}: ${describeRejectReason(order.rejectReason)}`);
      break;
  }
}
