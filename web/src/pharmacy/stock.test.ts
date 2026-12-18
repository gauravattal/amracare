import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { balanceText, changeError, conversionText, mrpOk, packsText, stockProblem } from './stock';

describe('stock on the web', () => {
  it('reads a conversion the way the counter says it', () => {
    const c = { units: 146, parts: [{ pack: 'Box', count: 1 }, { pack: 'Strip', count: 4 }, { count: 6 }], whole: true, price: '92.95', unitPrice: '7.15' };
    expect(conversionText(c, 'TABLET', 'en')).toBe('= 146 tablet(s) = 1 Box + 4 Strip + 6 tablet(s) · ₹92.95');
    expect(conversionText({ ...c, price: undefined }, 'TABLET', 'mr')).toMatch(/गोळी/);
  });
  it('lists packs and checks MRP', () => {
    const item = { baseUnit: 'CAPSULE' as const, packs: [{ id: 'a', name: 'Strip', units: 10, active: true }, { id: 'b', name: 'Old', units: 15, active: false }] };
    expect(packsText(item, 'en')).toBe('Strip of 10 capsule(s)');
    expect(mrpOk('35')).toBe(true);
    expect(mrpOk('35.50')).toBe(true);
    expect(mrpOk('35.505')).toBe(false);
    expect(mrpOk('-1')).toBe(false);
    expect(stockProblem(new ApiProblem(422, { code: 'batch-expired' }), 'en')).toMatch(/expired/);
  });
  it('reads a balance and checks a change before sending it (DEV-036)', () => {
    expect(balanceText({ qty: 23, baseUnit: 'CAPSULE', parts: [{ pack: 'Strip', count: 2 }, { count: 3 }] }, 'en')).toBe('2 Strip + 3 capsule(s)');
    expect(balanceText({ qty: 0, baseUnit: 'CAPSULE', parts: [] }, 'en')).toBe('0 capsule(s)');
    expect(changeError('issue', '10', '', '', 'a')).toBeNull();
    expect(changeError('issue', '-1', '', '', 'a')).toBe('errRxInput');
    expect(changeError('issue', '1.5', '', '', 'a')).toBe('errRxInput');
    expect(changeError('adjust', '-3', '', '', 'a')).toBe('errReasonNeeded');
    expect(changeError('adjust', '-3', 'Count', '', 'a')).toBeNull();
    expect(changeError('adjust', '0', 'Count', '', 'a')).toBe('errRxInput');
    expect(changeError('transfer', '5', '', 'a', 'a')).toBe('errSameLocation');
    expect(changeError('transfer', '5', '', 'b', 'a')).toBeNull();
    expect(stockProblem(new ApiProblem(422, { code: 'stock-insufficient' }), 'en')).toMatch(/Not enough stock/);
  });
});
