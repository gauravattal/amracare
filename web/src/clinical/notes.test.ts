import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { emptyNote, formOf, isBlank, lateText, noteProblem, sameText, stateText, textOf } from './notes';

describe('clinical notes', () => {
  it('trims fields and leaves empty ones out', () => {
    const f = { ...emptyNote(), chiefComplaint: '  Fever 3 days ', plan: '   ' };
    expect(textOf(f)).toEqual({ chiefComplaint: 'Fever 3 days' });
    expect(isBlank(f)).toBe(false);
    expect(isBlank({ ...emptyNote(), diagnosis: ' ' })).toBe(true);
  });
  it('round-trips a saved note and notices changes', () => {
    const saved = { diagnosis: 'Viral fever', plan: 'Fluids' };
    const f = formOf(saved);
    expect(f.history).toBe('');
    expect(sameText(saved, f)).toBe(true);
    expect(sameText(saved, { ...f, plan: 'Fluids ' })).toBe(true);
    expect(sameText(saved, { ...f, plan: 'Fluids, rest' })).toBe(false);
  });
  it('EC-21: says how late a note was signed only from 24 hours on', () => {
    const care = '2027-03-15T04:35:00Z';
    expect(lateText(care, '2027-03-16T04:34:00Z', 'en')).toBeNull();
    expect(lateText(care, '2027-03-16T05:35:00Z', 'en')).toBe('Signed 25 hours after the visit');
    expect(lateText(care, undefined, 'en')).toBeNull();
  });
  it('names states and problems in the chosen language', () => {
    expect(stateText('AMENDED', 'en')).toBe('Signed, amended');
    expect(noteProblem(new ApiProblem(422, { code: 'reason-required' }), 'en')).toMatch(/reason/);
    expect(noteProblem(new ApiProblem(403, {}), 'mr')).toMatch(/[\u0900-\u097F]/);
    expect(noteProblem(new Error('x'), 'en')).toBe(noteProblem(new ApiProblem(500, {}), 'en'));
  });
});
