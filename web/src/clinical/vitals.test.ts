import { describe, expect, it } from 'vitest';
import { ApiProblem } from '../api/client';
import type { Reading } from '../api/generated/amracare';
import { abnormal, ageSex, cToF, emptyVitals, fToC, levelClass, tempText, toRequest, vitalsProblem } from './vitals';

describe('vitals form', () => {
  it('converts °F to °C for the server', () => {
    expect(fToC(98.6)).toBe(37);
    expect(fToC(102)).toBe(38.9);
    expect(cToF(38.9)).toBe(102);
    const r = toRequest({ ...emptyVitals('F'), temp: '102', pulse: '118', sys: '164', dia: '98', glucose: '130', fasting: true }, 'p-1', 't-1', 'en');
    expect(r).toEqual({ ok: true, body: expect.objectContaining({ patientId: 'p-1', tokenId: 't-1', temperatureC: 38.9, pulse: 118,
      systolic: 164, diastolic: 98, glucoseMgDl: 130, glucoseFasting: true }) });
  });
  it('accepts °C as typed and a decimal comma', () => {
    const r = toRequest({ ...emptyVitals('C'), temp: '37,5', weight: '72.25' }, 'p', undefined, 'en');
    expect(r.ok && r.body).toMatchObject({ temperatureC: 37.5, weightKg: 72.25 });
  });
  it('refuses impossible values, an empty form and half a blood pressure', () => {
    const bad = toRequest({ ...emptyVitals('C'), temp: '98.6', spo2: '101', pulse: '7x' }, 'p', undefined, 'en');
    expect(bad).toEqual({ ok: false, errors: {
      temp: 'Temperature: enter 30–45.', pulse: 'Pulse (per minute): enter 20–250.', spo2: 'SpO₂ (%): enter 50–100.' } });
    expect(toRequest(emptyVitals(), 'p', undefined, 'en')).toEqual({ ok: false, errors: { form: 'Enter at least one value.' } });
    expect(toRequest({ ...emptyVitals(), sys: '120' }, 'p', undefined, 'en')).toEqual({ ok: false, errors: { dia: 'Give both blood pressure numbers.' } });
    expect(toRequest({ ...emptyVitals(), sys: '80', dia: '90' }, 'p', undefined, 'en'))
      .toEqual({ ok: false, errors: { sys: 'The upper number must be higher than the lower one.' } });
  });
});

describe('flags', () => {
  const reading = { assessment: [
    { measure: 'PULSE', value: '118 /min', level: 'HIGH', usual: '60–100 /min' },
    { measure: 'SPO2', value: '86 %', level: 'CRITICAL_LOW', usual: '94–100 %' },
    { measure: 'TEMPERATURE', value: '37.0 °C', level: 'NORMAL', usual: '36.0–37.9 °C' },
  ] } as unknown as Reading;
  it('lists only out-of-range values, the most serious first', () => {
    expect(abnormal(reading).map((f) => f.measure)).toEqual(['SPO2', 'PULSE']);
    expect(abnormal(undefined)).toEqual([]);
    expect(levelClass('CRITICAL_LOW')).toBe('flag critical');
    expect(levelClass('HIGH')).toBe('flag warn');
    expect(levelClass('NORMAL')).toBe('flag ok');
  });
  it('writes age and sex, months for babies, and marks estimated ages', () => {
    expect(ageSex({ ageYears: 52, ageMonths: 630, ageEstimated: true, sex: 'FEMALE' }, 'en')).toBe('52 y, Female (about)');
    expect(ageSex({ ageYears: 0, ageMonths: 8, ageEstimated: false, sex: 'MALE' }, 'en')).toBe('8 m, Male');
    expect(ageSex({ ageMonths: undefined, ageEstimated: false, sex: undefined }, 'en')).toBe('');
  });
  it('shows both temperature units and explains refusals', () => {
    expect(tempText(38.9)).toBe('38.9 °C (102.0 °F)');
    expect(vitalsProblem(new ApiProblem(422, { code: 'bp-order' }), 'en')).toBe('The upper number must be higher than the lower one.');
  });
});
