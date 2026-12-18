import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { doseLine, messageStatusText, issueText, lineError, linesFrom, newLine, rxProblem, splitList, toInputs, unresolved } from './rx';

const amox = { id: 'd1', label: 'Amoxicillin 250 mg/5 ml syrup', doseUnit: 'ML' as const };

describe('prescription editor rules', () => {
  it('checks dose and days', () => {
    const l = newLine(amox);
    expect(lineError(l)).toBe('errRxDose');
    expect(lineError({ ...l, dose: '0' })).toBe('errRxDose');
    expect(lineError({ ...l, dose: '2,5' })).toBeNull();
    expect(lineError({ ...l, dose: '5', days: '0' })).toBe('errRxDays');
    expect(lineError({ ...l, dose: '5', days: '1.5' })).toBe('errRxDays');
    expect(lineError({ ...l, dose: '5', days: '' })).toBeNull();
  });
  it('turns lines into the request and back', () => {
    const l = { ...newLine(amox), dose: '2,5', frequency: 'TDS' as const, days: '', instructions: '  shake well ', override: ' ' };
    expect(toInputs([l])).toEqual([{ drugId: 'd1', dose: 2.5, frequency: 'TDS', durationDays: undefined, timing: 'AFTER_FOOD',
      instructions: 'shake well', overrideReason: undefined }]);
    const back = linesFrom([{ line: 1, drugId: 'd1', drugName: amox.label, form: 'SYRUP', strength: '250 mg/5 ml', ingredients: ['amoxicillin'],
      dose: 5, doseUnit: 'ML', frequency: 'TDS', durationDays: 5, route: 'ORAL', timing: 'AFTER_FOOD', issues: [], overrideReason: 'ok' }]);
    expect(back[0]).toMatchObject({ dose: '5', days: '5', override: 'ok', label: amox.label });
  });
  it('says what the checks found, in each language', () => {
    expect(issueText({ code: 'ALLERGY_CLASS', severity: 'STOP', subject: 'Penicillin' }, 'en')).toBe('Allergy to Penicillin: this medicine is in that group.');
    expect(issueText({ code: 'DOSE_ABOVE_RANGE', severity: 'STOP', dailyMg: 1500, limitMg: 1080 }, 'en'))
      .toBe('Above the child dose for this weight: 1500 mg a day, highest 1080 mg.');
    expect(issueText({ code: 'DUPLICATE_ACTIVE', severity: 'WARN', subject: 'Dolo 650', otherDoctor: 'Dr. Kale' }, 'hi')).toMatch(/Dr\. Kale/);
    expect(issueText({ code: 'WEIGHT_MISSING', severity: 'WARN' }, 'mr')).toMatch(/[\u0900-\u097F]/);
  });
  it('finds stops still without a reason', () => {
    const a = newLine(amox), b = { ...newLine(amox), override: 'tolerated before' };
    const stop = { code: 'ALLERGY_CLASS' as const, severity: 'STOP' as const };
    const checked = [a, b].map((x, i) => ({ line: i + 1, drugId: x.drugId, drugName: x.label, doseUnit: 'ML' as const, issues: [stop], needsOverride: true }));
    expect(unresolved([a, b], checked)).toEqual([0]);
    expect(unresolved([a], undefined)).toEqual([]);
  });
  it('writes a dose line and maps problems', () => {
    expect(doseLine({ dose: 1, doseUnit: 'TABLET', frequency: 'BD', durationDays: 5, timing: 'AFTER_FOOD' }, 'en'))
      .toBe('1 tablet(s) · Twice a day (BD) · 5 days · After food');
    expect(doseLine({ dose: 1, doseUnit: 'TABLET', frequency: 'OD', timing: 'ANY' }, 'en')).toBe('1 tablet(s) · Once a day (OD) · Until told to stop');
    expect(rxProblem(new ApiProblem(422, { code: 'override-required' }), 'en')).toMatch(/reason/);
    expect(splitList('a, b ,,c;d')).toEqual(['a', 'b', 'c', 'd']);
  });
  it('says what happened to a message', () => {
    expect(messageStatusText('skipped_no_app', 'en')).toMatch(/no app/);
    expect(messageStatusText('delivered', 'mr')).toMatch(/[\u0900-\u097F]/);
    expect(messageStatusText('something_new', 'en')).toBe('something_new');
    expect(messageStatusText(undefined, 'en')).toBe('');
    expect(rxProblem(new ApiProblem(422, { code: 'no-phone' }), 'en')).toMatch(/no mobile number/);
  });
});
