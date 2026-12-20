import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { billingProblem, inr, lineTotal, taxRate } from './billing';

describe('billing on the web (DEV-040)', () => {
  it('previews a line exactly in paise', () => {
    expect(lineTotal(3, '99.99', '0.50')).toBe('299.47');
    expect(lineTotal(7, '10', '')).toBe('70.00');
    expect(lineTotal(1, '10', '10.01')).toBeNull();
    expect(lineTotal(0, '10', '')).toBeNull();
    expect(lineTotal(1, '10.001', '')).toBeNull();
    expect(inr('699.00')).toBe('₹699.00');
    expect(taxRate('GST_18')).toBe(18);
    expect(taxRate('EXEMPT')).toBe(0);
  });
  it('translates refusals', () => {
    expect(billingProblem(new ApiProblem(422, { code: 'already-billed' }), 'en')).toMatch(/another bill/);
    expect(billingProblem(new ApiProblem(403, { code: 'forbidden' }), 'mr')).not.toBe('');
  });
});
