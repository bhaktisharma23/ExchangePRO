import { describe, expect, it } from 'vitest';
import { add, compare, floorToTick, fromUnits, isDecimal, isMultipleOf, multiply, sign, subtract, toUnits } from './decimal';

describe('decimal', () => {
  it('is exact where floating point is not', () => {
    expect(0.1 + 0.2).not.toBe(0.3); // the reason this module exists
    expect(add('0.1', '0.2')).toBe('0.3000');
    expect(multiply('1500.05', 3)).toBe('4500.1500');
    expect(multiply('0.05', 1_000_000)).toBe('50000.0000');
    expect(subtract('100000.0000', '99999.9999')).toBe('0.0001');
  });

  it('converts to and from integer units', () => {
    expect(toUnits('1500.05')).toBe(15000500n);
    expect(toUnits('-2.5')).toBe(-25000n);
    expect(fromUnits(15000500n)).toBe('1500.0500');
    expect(fromUnits(-25000n)).toBe('-2.5000');
    expect(fromUnits(5n)).toBe('0.0005');
  });

  it('validates input', () => {
    expect(isDecimal('12')).toBe(true);
    expect(isDecimal('12.3456')).toBe(true);
    expect(isDecimal('12.34567')).toBe(false);
    expect(isDecimal('1e5')).toBe(false);
    expect(isDecimal('12.')).toBe(false);
    expect(isDecimal('abc')).toBe(false);
    expect(() => toUnits('1,000')).toThrow();
  });

  it('compares, checks ticks and signs', () => {
    expect(compare('100.0', '100')).toBe(0);
    expect(compare('99.99', '100')).toBe(-1);
    expect(isMultipleOf('101.05', '0.05')).toBe(true);
    expect(isMultipleOf('101.03', '0.05')).toBe(false);
    expect(sign('-0.0001')).toBe(-1);
    expect(sign('0.0000')).toBe(0);
  });

  it('snaps prices down to the tick', () => {
    expect(floorToTick('1500.0730', '0.0500')).toBe('1500.05');
    expect(floorToTick('1500.1000', '0.05')).toBe('1500.10');
    expect(floorToTick('99.99', '0.05')).toBe('99.95');
  });
});
