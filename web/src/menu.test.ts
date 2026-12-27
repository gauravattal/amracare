import { describe, expect, it } from 'vitest';
import { MENU, menuFor, screenFor } from './menu';

const ids = (perms: string[]) => menuFor(perms).map((m) => m.id);

describe('menu', () => {
  it('In-patients for the desk, nurses and doctors (DEV-051)', () => expect(ids(['BED_MANAGE'])).toEqual(['inpatients', 'ward']));
  it('In-patients for billing, for final bills and pre-authorisations (DEV-060)', () =>
    expect(ids(['PATIENT_READ', 'BILL_CREATE', 'PAYMENT_COLLECT', 'BILL_DISCOUNT', 'CLAIM_MANAGE'])).toEqual(['inpatients', 'billing', 'claims']));
  it('doctor payouts for payroll viewers and rule keepers (DEV-075)', () => {
    expect(ids(['PAYROLL_VIEW'])).toEqual(['payouts', 'payroll']);
    expect(ids(['PAYOUT_MANAGE'])).toEqual(['payouts']);
  });
  it('the duty roster for all staff (DEV-077)', () => expect(ids(['ROSTER_VIEW'])).toEqual(['roster', 'attendance']));
  it('Tally export for those who export (DEV-082)', () => expect(ids(['TALLY_EXPORT'])).toEqual(['tally']));
  it('shows nothing without permissions', () => expect(ids([])).toEqual([]));
  it('reception sees reception, the OPD queue and billing (same permissions as the server gives the role)', () =>
    expect(ids(['PATIENT_REGISTER', 'PATIENT_READ', 'QUEUE_MANAGE', 'PAYMENT_COLLECT'])).toEqual(['reception', 'queue', 'inpatients', 'billing']));
  it('a doctor sees the OPD queue and OPD (stock look-ups happen inside OPD)', () =>
    expect(ids(['PATIENT_READ', 'PATIENT_READ_CLINICAL', 'QUEUE_MANAGE', 'CONSULT_WRITE', 'PRESCRIPTION_WRITE', 'DISCHARGE_SIGN', 'STOCK_READ'])).toEqual(['queue', 'opd', 'teleconsult', 'inpatients']));
  it('an admin sees Reception to merge duplicate records (DEV-022)', () =>
    expect(ids(['PATIENT_READ', 'PATIENT_MERGE', 'REPORTS_VIEW', 'AUDIT_VIEW', 'STAFF_MANAGE'])).toEqual(['reception', 'reports', 'audit', 'staff']));
  it('Doctor schedules for anyone who reads or manages them (DEV-025)', () => {
    expect(ids(['PATIENT_REGISTER', 'PATIENT_READ', 'QUEUE_MANAGE', 'SCHEDULE_READ'])).toEqual(['reception', 'queue', 'schedules', 'inpatients']);
    expect(ids(['PATIENT_REGISTER', 'APPOINTMENT_MANAGE', 'SCHEDULE_READ'])).toEqual(['reception', 'appointments', 'schedules', 'inpatients']);
    expect(ids(['SCHEDULE_MANAGE'])).toEqual(['schedules']);
    expect(ids(['DISPENSE', 'STOCK_ADJUST', 'PATIENT_READ'])).not.toContain('schedules');
  });
    it('one matching permission is enough', () => expect(ids(['STOCK_ADJUST'])).toEqual(['pharmacy']));
  it('looking up stock alone is not a pharmacy desk', () => expect(ids(['STOCK_READ'])).toEqual([]));
  it('keeping the medicine list opens the pharmacy (item master) and Medicines (DEV-034)', () =>
    expect(ids(['DRUG_MANAGE'])).toEqual(['pharmacy', 'medicines']));
  it('keeps menu order whatever the permission order', () =>
    expect(ids(['AUDIT_VIEW', 'DISPENSE', 'PATIENT_REGISTER'])).toEqual(['reception', 'inpatients', 'pharmacy', 'audit']));
  it('Settings for admins and owners (SETTINGS_MANAGE, DEV-026A)', () => {
    expect(ids(['PATIENT_READ', 'PATIENT_MERGE', 'SETTINGS_MANAGE', 'STAFF_MANAGE'])).toEqual(['reception', 'ward', 'staff', 'setup', 'settings']);   // DEV-020 Set up; DEV-050 wards and beds are set up on Ward & nursing
    expect(ids(['PATIENT_REGISTER', 'APPOINTMENT_MANAGE'])).not.toContain('settings');
  });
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
