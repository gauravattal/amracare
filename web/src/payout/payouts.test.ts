import { describe, expect, it } from 'vitest';
import { monthName, monthOf, percent, ruleText, scopeText } from './payouts';

describe('payouts (DEV-075)', () => {
  it('words a rule and its scope', () => {
    expect(ruleText({ method: 'PERCENT', percent: '60.00' }, 'en')).toBe('60% of the line');
    expect(ruleText({ method: 'PERCENT', percent: '12.50' }, 'en')).toBe('12.5% of the line');
    expect(ruleText({ method: 'FIXED', amount: '100.00' }, 'en')).toBe('₹100.00 a unit');
    expect(ruleText({ method: 'PER_VISIT', amount: '250.00' }, 'en')).toBe('₹250.00 a visit');
    expect(ruleText({ method: 'NONE' }, 'en')).toBe('Nothing');
    expect(scopeText({ doctorName: 'Dr Kale', chargeKind: 'CONSULTATION' }, 'en')).toBe('Dr Kale · Consultations');
    expect(scopeText({ chargeItemName: 'ECG' }, 'en')).toBe('Any doctor · ECG');
    expect(scopeText({}, 'en')).toBe('Any doctor · All charges');
  });
  it('reads percentages and months', () => {
    expect(percent('60')).toBe('60');
    expect(percent('12.5%')).toBe('12.5');
    expect(percent('0')).toBeNull();
    expect(percent('101')).toBeNull();
    expect(monthOf('2027-11-28')).toBe('2027-11');
    expect(monthName('2027-11', 'en')).toBe('November 2027');
  });
});
