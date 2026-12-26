import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { Coverage } from '../api/generated/amracare';
import { coverageProblem, coverLine, wholeRupees } from './coverage';

const base: Coverage = { id: 'c', patientId: 'p', payerId: 'y', payerName: 'Star Health', payerKind: 'INSURER', memberNumber: 'SH-1', relation: 'SELF',
  state: 'CURRENT', createdAt: '2027-11-10T04:30:00Z', createdBy: 'Rita' };

describe('coverage rules', () => {
  it('reads whole rupees', () => {
    expect(wholeRupees('5,00,000')).toBe('500000');
    expect(wholeRupees('')).toBeUndefined();
    expect(wholeRupees('12.5')).toBeNull();
  });
  it('words a cover in one line', () => {
    expect(coverLine(base, 'en')).toBe('Star Health · Member no. SH-1');
    expect(coverLine({ ...base, planName: 'Comprehensive', relation: 'SPOUSE', holderName: 'Sunita Kale', validTo: '2028-03-31', copayPercent: 10,
      roomRentLimit: '3000.00' }, 'en')).toBe('Star Health · Comprehensive · Member no. SH-1 · Cover of Sunita Kale (spouse) · … – 2028-03-31 · Room rent up to ₹3000.00 a day · Patient pays 10%');
  });
  it('words the refusals', () => {
    expect(coverageProblem(new ApiProblem(422, { code: 'coverage-exists' }), 'en')).toContain('already');
  });
});
