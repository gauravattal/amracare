import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { dischargeProblem, FIELDS, instantToIst, istToInstant, missing, NEEDED, TYPES } from './discharge';

describe('discharge (DEV-059, EC-34)', () => {
  it('asks each type for what it needs, and shows every needed field', () => {
    for (const t of TYPES) expect(NEEDED[t].every((f) => FIELDS[t].includes(f))).toBe(true);
    expect(missing('DAMA', { diagnosis: 'Pneumonia', damaReason: '  ' })).toEqual(['conditionAtDischarge', 'damaReason', 'risksExplained', 'takenBy', 'takenByRelation']);
    expect(missing('DEATH', { diagnosis: 'MI', causeImmediate: 'VF', causeUnderlying: 'CAD', mannerOfDeath: 'NATURAL', pronouncedBy: 'Dr. Joshi' })).toEqual([]);
    expect(FIELDS.ABSCONDED).not.toContain('medicines');
  });
  it('reads and writes the time in IST', () => {
    expect(istToInstant('2027-09-06T23:50')).toBe('2027-09-06T18:20:00Z');
    expect(instantToIst('2027-09-06T18:20:00Z')).toBe('2027-09-06T23:50');
    expect(istToInstant('6 Sep')).toBeNull();
  });
  it('says what was refused', () => {
    expect(dischargeProblem(new ApiProblem(422, { code: 'discharge-in-future' }), 'en')).toBe('The time is in the future.');
    expect(dischargeProblem(new ApiProblem(422, { code: 'discharge-changed' }), 'en')).toMatch(/Someone else/);
  });
});
