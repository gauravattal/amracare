import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { Location } from '../api/generated/amracare';
import { defaultGive, indentProblem, parError, supplyStores, wardStores } from './indents';

describe('ward store indents', () => {
  it('gives what was asked for, or what the store has if less', () => {
    expect(defaultGive({ requestedUnits: 25, availableAtSupply: 200 })).toBe(25);
    expect(defaultGive({ requestedUnits: 25, availableAtSupply: 7 })).toBe(7);
    expect(defaultGive({ requestedUnits: 25, availableAtSupply: 0 })).toBe(0);
  });
  it('sorts ward stores from the stores that supply them', () => {
    const l = (name: string, kind: string, active = true) => ({ id: name, name, kind, active, facilityId: 'f', version: 1 }) as Location;
    const all = [l('Main store', 'STORE'), l('Ward 2', 'WARD'), l('Ward 1', 'WARD'), l('Quarantine', 'QUARANTINE'), l('Counter', 'DISPENSARY'), l('Old', 'WARD', false)];
    expect(wardStores(all).map((x) => x.name)).toEqual(['Ward 1', 'Ward 2']);
    expect(supplyStores(all).map((x) => x.name)).toEqual(['Counter', 'Main store']);
  });
  it('wants whole numbers and a par above the minimum', () => {
    expect(parError('10', '30')).toBeNull();
    expect(parError('10', '10')).toBe('inErrParMin');
    expect(parError('1.5', '30')).toBe('inErrNumbers');
    expect(parError('', '30')).toBe('inErrNumbers');
  });
  it('says why the store could not issue', () => {
    expect(indentProblem(new ApiProblem(422, { code: 'stock-insufficient', detail: 'Gauze: Only 3 left in Main store. Give fewer or none.' }), 'en')).toContain('Only 3 left');
    expect(indentProblem(new ApiProblem(422, { code: 'indent-not-open' }), 'en')).toMatch(/already been issued/);
    expect(indentProblem(new ApiProblem(400, {}), 'en')).toBe('Give whole numbers.');
  });
});
