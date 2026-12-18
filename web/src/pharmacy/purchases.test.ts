import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { lineAmount, lineError, paise, purchaseProblem, rupeesText } from './purchases';

describe('goods receipt on the web (DEV-035)', () => {
  it('works out a line like the server: discount, then GST, each half-up to the paisa', () => {
    expect(lineAmount(3, '500', '10', '12')).toBe(151200n);         // ₹1,350 + ₹162
    expect(lineAmount(2, '600', '', '0')).toBe(120000n);
    expect(lineAmount(1, '33.33', '7.5', '5')).toBe(3237n);          // 3083.025 → 3083; + 154.15 → 154
    expect(lineAmount(0, '10', '0', '12')).toBe(0n);                 // free packs only
    expect(lineAmount(1, '10', '101', '12')).toBeNull();
    expect(lineAmount(1, '10', '0', '41')).toBeNull();
    expect(lineAmount(1, '10.505', '0', '5')).toBeNull();
    expect(rupeesText(151200n)).toBe('1512.00');
    expect(rupeesText(5n)).toBe('0.05');
    expect(paise('12.5')).toBe(1250n);
  });
  it('checks a line and translates refusals', () => {
    const l = { itemId: 'i', packId: 'p', qty: '3', free: '1', rate: '500', discount: '10', gst: '12', batchNo: 'g1', expiry: '2028-06', mrp: '70', mrpPackId: 'p' };
    expect(lineError(l)).toBeNull();
    expect(lineError({ ...l, itemId: '' })).toBe('errGrnItem');
    expect(lineError({ ...l, qty: '0', free: '0' })).toBe('errGrnLine');
    expect(lineError({ ...l, expiry: '2028-13' })).toBe('errGrnLine');
    expect(lineError({ ...l, mrp: '70.001' })).toBe('errMrp');
    expect(purchaseProblem(new ApiProblem(422, { code: 'rate-above-mrp' }), 'en')).toMatch(/above its MRP/);
    expect(purchaseProblem(new ApiProblem(422, { code: 'invoice-received' }), 'mr')).toMatch(/बिल/);
  });
});
