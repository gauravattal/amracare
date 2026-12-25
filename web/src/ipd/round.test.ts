import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { Reading } from '../api/generated/amracare';
import { istTime, polyline, recordable, roundProblem, series, shiftDay } from './round';

describe('medicine round helpers', () => {
  it('shows times in IST and moves between days', () => {
    expect(istTime('2027-03-08T08:30:00Z')).toBe('14:00');
    expect(shiftDay('2027-03-01', -1)).toBe('2027-02-28');
    expect(shiftDay('2027-12-31', 1)).toBe('2028-01-01');
  });
  it('lets the nurse record due and overdue doses only', () => {
    expect(['UPCOMING', 'DUE', 'OVERDUE', 'RECORDED'].filter((s) => recordable(s as never))).toEqual(['DUE', 'OVERDUE']);
  });
  it('builds the vitals chart from readings since admission, oldest first, without voided ones', () => {
    const r = (at: string, pulse?: number, voided = false) => ({ recordedAt: at, pulse, voidedAt: voided ? at : undefined }) as unknown as Reading;
    const pts = series([r('2027-03-08T10:00:00Z', 90), r('2027-03-07T10:00:00Z', 70), r('2027-03-08T06:00:00Z', 110, true), r('2027-03-08T08:00:00Z'), r('2027-03-08T09:00:00Z', 100)],
      '2027-03-08T03:00:00Z', (x) => x.pulse);
    expect(pts).toEqual([{ at: '2027-03-08T09:00:00Z', value: 100 }, { at: '2027-03-08T10:00:00Z', value: 90 }]);
    expect(polyline(pts, 100, 40)).toBe('0.0,4.0 100.0,36.0');
    expect(polyline([], 100, 40)).toBe('');
  });
  it('names a wrong wristband first', () => {
    expect(roundProblem(new ApiProblem(422, { code: 'wristband-mismatch', detail: "This wristband is Ravi (IP/2627/000002)'s, not Sita's." }), 'en')).toContain('Ravi');
    expect(roundProblem(new ApiProblem(422, { code: 'wristband-mismatch', detail: 'x' }), 'mr')).not.toBe('x');
    expect(roundProblem(new ApiProblem(422, { code: 'wristband-needed' }), 'en')).toMatch(/scan/i);
  });
});
