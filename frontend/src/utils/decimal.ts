/**
 * Exact decimal arithmetic for money, using integers.
 *
 * JavaScript numbers are binary floating point: 0.1 + 0.2 === 0.30000000000000004, and 1500.05 * 3 is not exactly
 * 4500.15. Every amount the API sends is a decimal STRING with at most 4 decimals, so we convert it to a BigInt
 * count of 1/10,000ths ("units"), do integer maths, and convert back. Results are exact, like the backend's
 * BigDecimal.
 */
const SCALE = 4;
const FACTOR = 10n ** BigInt(SCALE);
const DECIMAL = /^-?\d+(\.\d+)?$/;

/** True if `value` is a plain decimal number with at most `maxDecimals` decimals ("12", "12.5", "0.05"). */
export function isDecimal(value: string, maxDecimals = SCALE): boolean {
  const v = value.trim();
  if (!DECIMAL.test(v)) return false;
  const fraction = v.split('.')[1];
  return fraction === undefined || fraction.length <= maxDecimals;
}

/** "1500.05" -> 15000500n. Throws for anything that is not a decimal with at most 4 decimals. */
export function toUnits(value: string): bigint {
  const v = value.trim();
  if (!isDecimal(v)) throw new Error(`Not a decimal amount: ${value}`);
  const negative = v.startsWith('-');
  const [whole, fraction = ''] = (negative ? v.slice(1) : v).split('.');
  const units = BigInt(whole ?? '0') * FACTOR + BigInt(fraction.padEnd(SCALE, '0'));
  return negative ? -units : units;
}

/** 15000500n -> "1500.0500" (always 4 decimals, like the API). */
export function fromUnits(units: bigint): string {
  const negative = units < 0n;
  const abs = negative ? -units : units;
  const whole = abs / FACTOR;
  const fraction = (abs % FACTOR).toString().padStart(SCALE, '0');
  return `${negative ? '-' : ''}${whole}.${fraction}`;
}

/** price x whole quantity, exactly: ("1500.05", 3) -> "4500.1500". */
export function multiply(price: string, quantity: number | bigint): string {
  return fromUnits(toUnits(price) * BigInt(quantity));
}

export function add(a: string, b: string): string {
  return fromUnits(toUnits(a) + toUnits(b));
}

export function subtract(a: string, b: string): string {
  return fromUnits(toUnits(a) - toUnits(b));
}

/** -1, 0 or 1, like Java's compareTo. */
export function compare(a: string, b: string): -1 | 0 | 1 {
  const d = toUnits(a) - toUnits(b);
  return d < 0n ? -1 : d > 0n ? 1 : 0;
}

/** True if `price` is an exact multiple of `tick` ("101.05" on tick "0.05" -> true, "101.03" -> false). */
export function isMultipleOf(price: string, tick: string): boolean {
  const t = toUnits(tick);
  return t > 0n && toUnits(price) % t === 0n;
}

/** Sign of an amount: -1, 0 or 1. */
export function sign(value: string): -1 | 0 | 1 {
  return compare(value, '0');
}

/** Rounds DOWN to a multiple of `tick` and returns 2 decimals ("1500.0730", "0.05" -> "1500.05"). */
export function floorToTick(price: string, tick: string): string {
  const t = toUnits(tick);
  const p = toUnits(price);
  const snapped = t > 0n ? (p / t) * t : p;
  return fromUnits(snapped).replace(/(\.\d{2})\d*$/, '$1');
}
