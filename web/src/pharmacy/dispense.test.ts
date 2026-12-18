import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import { dispenseProblem, doseText, returnError, toGive } from './dispense';
import { changeError } from './stock';

describe('dispensing on the web (DEV-037)', () => {
  it('works out what is left to give and how a line reads', () => {
    expect(toGive({ suggestedQty: 15, dispensedQty: 0 })).toBe('15');
    expect(toGive({ suggestedQty: 15, dispensedQty: 10 })).toBe('5');
    expect(toGive({ suggestedQty: 15, dispensedQty: 20 })).toBe('0');
    expect(toGive({ suggestedQty: undefined, dispensedQty: 0 })).toBe('');
    expect(doseText({ dose: 1, doseUnit: 'TABLET', frequency: 'TDS', durationDays: 5 }, 'en')).toBe('1 tablet · three times a day · 5 days');
    expect(doseText({ dose: 2.5, doseUnit: 'ML', frequency: 'SOS' }, 'hi')).toBe('2.5 ml · ज़रूरत पर');
  });
  it('translates refusals and checks a write-off', () => {
    expect(dispenseProblem(new ApiProblem(422, { code: 'batch-recalled' }), 'en')).toMatch(/recalled/);
    expect(dispenseProblem(new ApiProblem(422, { code: 'rx-changed' }), 'en')).toMatch(/doctor changed/);
    expect(dispenseProblem(new ApiProblem(422, { code: 'location-quarantine' }), 'mr')).toMatch(/विलगीकरण/);
    expect(changeError('writeoff', '5', '', '', 'a')).toBe('errReasonNeeded');
    expect(changeError('writeoff', '5', 'Broken', '', 'a')).toBeNull();
    expect(changeError('writeoff', '-5', 'Broken', '', 'a')).toBe('errRxInput');
  });
  it('checks a return before sending it (DEV-038)', () => {
    expect(returnError('', 25, 10)).toBeNull();
    expect(returnError('20', 25, 10)).toBeNull();
    expect(returnError('5', 25, 10)).toBe('errNotSealed');
    expect(returnError('30', 25, 10)).toBe('errReturnTooMany');
    expect(returnError('2.5', 25, 1)).toBe('errRxInput');
    expect(dispenseProblem(new ApiProblem(422, { code: 'location-counting' }), 'en')).toMatch(/being counted/);
  });
});
