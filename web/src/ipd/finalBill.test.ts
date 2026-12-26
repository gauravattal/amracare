import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { approvedRupees, finalBillProblem } from './finalBill';

describe('final bill rules', () => {
  it('reads an approval in whole rupees', () => {
    expect(approvedRupees('40,000')).toBe('40000');
    expect(approvedRupees(' ₹ 4000 ')).toBe('4000');
    expect(approvedRupees('0')).toBe('0');
    expect(approvedRupees('4000.50')).toBeNull();
    expect(approvedRupees('')).toBeNull();
  });
  it('words the refusals', () => {
    expect(finalBillProblem(new ApiProblem(422, { code: 'preauth-waiting' }), 'en')).toContain('not answered');
    expect(finalBillProblem(new ApiProblem(422, { code: 'split-changed' }), 'en')).toContain('changed');
    expect(finalBillProblem(new ApiProblem(403, { code: 'forbidden' }), 'en')).toBe(finalBillProblem(new ApiProblem(403, { code: 'other' }), 'en'));
  });
});
