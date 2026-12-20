import { describe, expect, it } from 'vitest';
import { change, inr, istToday, minutesAgo, paise, range, shares } from './dashboard';

describe('owner dashboard helpers', () => {
  it('works out each period from today in India', () => {
    expect(istToday(Date.parse('2026-12-20T19:00:00Z'))).toBe('2026-12-21');   // half past midnight in India
    expect(range('today', '2026-12-21')).toEqual({ from: '2026-12-21', to: '2026-12-21' });
    expect(range('yesterday', '2026-03-01')).toEqual({ from: '2026-02-28', to: '2026-02-28' });
    expect(range('7', '2026-12-21')).toEqual({ from: '2026-12-15', to: '2026-12-21' });
    expect(range('30', '2026-12-21')).toEqual({ from: '2026-11-22', to: '2026-12-21' });
    expect(range('month', '2026-12-21')).toEqual({ from: '2026-12-01', to: '2026-12-21' });
    expect(range('lastMonth', '2027-01-05')).toEqual({ from: '2026-12-01', to: '2026-12-31' });
    expect(range('lastMonth', '2028-03-10')).toEqual({ from: '2028-02-01', to: '2028-02-29' });
  });

  it('reads and writes rupees exactly, with Indian grouping', () => {
    expect(paise('1234.5')).toBe(123450n);
    expect(paise('-0.05')).toBe(-5n);
    expect(inr('112770.00')).toBe('₹1,12,770');
    expect(inr('12345678.50')).toBe('₹1,23,45,678.50');
    expect(inr('370.00', true)).toBe('₹370.00');
    expect(inr('-37.00')).toBe('−₹37');
    expect(inr('0.00')).toBe('₹0');
  });

  it('compares with the period before', () => {
    expect(change('1500.00', '1000.00')).toBe(50);
    expect(change('750.00', '1000.00')).toBe(-25);
    expect(change(12, 10)).toBe(20);
    expect(change('10.00', '0.00')).toBeNull();
    expect(change(0, 0)).toBeNull();
  });

  it('says how fresh the figures are and scales the bars', () => {
    expect(minutesAgo('2026-12-20T10:00:00Z', Date.parse('2026-12-20T10:04:59Z'))).toBe(4);
    expect(minutesAgo('2026-12-20T10:00:30Z', Date.parse('2026-12-20T10:00:00Z'))).toBe(0);
    expect(minutesAgo(null)).toBeNull();
    expect(shares([0n, 50n, 100n, -5n])).toEqual([0, 0.5, 1, 0]);
    expect(shares([0n, 0n])).toEqual([0, 0]);
  });
});
