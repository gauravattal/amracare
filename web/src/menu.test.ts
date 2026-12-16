import { describe, expect, it } from 'vitest';
import { MENU, menuFor, screenFor } from './menu';

const ids = (perms: string[]) => menuFor(perms).map((m) => m.id);

describe('menu', () => {
  it('shows nothing without permissions', () => expect(ids([])).toEqual([]));
  it('reception sees reception and billing (same permissions as the server gives the role)', () =>
    expect(ids(['PATIENT_REGISTER', 'PATIENT_READ', 'QUEUE_MANAGE', 'PAYMENT_COLLECT'])).toEqual(['reception', 'billing']));
  it('a doctor sees OPD only', () =>
    expect(ids(['PATIENT_READ', 'PATIENT_READ_CLINICAL', 'CONSULT_WRITE', 'PRESCRIPTION_WRITE', 'DISCHARGE_SIGN'])).toEqual(['opd']));
  it('one matching permission is enough', () => expect(ids(['STOCK_READ'])).toEqual(['pharmacy']));
  it('keeps menu order whatever the permission order', () =>
    expect(ids(['AUDIT_VIEW', 'DISPENSE', 'PATIENT_REGISTER'])).toEqual(['reception', 'pharmacy', 'audit']));
  it('platform operations only with OPS_MANAGE', () => {
    expect(ids(MENU.flatMap((m) => m.anyOf).filter((p) => p !== 'OPS_MANAGE'))).not.toContain('ops');
    expect(ids(['OPS_MANAGE'])).toEqual(['ops']);
  });
  it('every path is unique', () => expect(new Set(MENU.map((m) => m.path)).size).toBe(MENU.length));
  it('screenFor: allowed, denied and unknown paths', () => {
    expect(screenFor('/pharmacy', ['DISPENSE'])).toMatchObject({ id: 'pharmacy' });
    expect(screenFor('/payroll', ['DISPENSE'])).toBe('denied');
    expect(screenFor('/', ['DISPENSE'])).toBe('home');
    expect(screenFor('/nope', [])).toBe('home');
  });
});
