import { describe, expect, it } from 'vitest';
import { lastMonth, monthName } from './payroll';

describe('payroll (DEV-079)', () => {
  it('offers last month and names it', () => {
    expect(lastMonth('2028-04-01')).toBe('2028-03');
    expect(lastMonth('2028-01-15')).toBe('2027-12');
    expect(monthName('2028-03', 'en')).toBe('March 2028');
  });
});
