// DEV-014: the staff menu. An item shows when the user has ANY of its permissions (from GET /api/me, which the
// server works out from Keycloak roles: docs/DEVELOPMENT.md 8.3). A desk shows for the permissions that do that
// desk's work: a doctor manages the OPD queue and looks up stock, but neither makes Reception or Pharmacy their desk. Hiding an item is only a convenience: every API
// call is still checked on the server.
import type { Key } from './i18n';

export interface MenuItem { id: string; path: string; label: Key; anyOf: readonly string[] }

export const MENU: readonly MenuItem[] = [
  { id: 'reception', path: '/reception', label: 'reception', anyOf: ['PATIENT_REGISTER', 'PATIENT_MERGE'] }, // admins merge duplicates here
  { id: 'appointments', path: '/appointments', label: 'appointments', anyOf: ['APPOINTMENT_MANAGE'] },   // DEV-026
  { id: 'queue', path: '/queue', label: 'queue', anyOf: ['QUEUE_MANAGE'] },   // DEV-027
  { id: 'triage', path: '/triage', label: 'triage', anyOf: ['VITALS_WRITE'] },   // DEV-029
  { id: 'opd', path: '/opd', label: 'opd', anyOf: ['CONSULT_WRITE', 'PRESCRIPTION_WRITE'] },
  { id: 'schedules', path: '/schedules', label: 'schedules', anyOf: ['SCHEDULE_READ', 'SCHEDULE_MANAGE'] },   // DEV-025
  { id: 'teleconsult', path: '/teleconsult', label: 'teleconsult', anyOf: ['CONSULT_WRITE'] },   // DEV-095: teleconsultations (guidelines 2020)
  { id: 'inpatients', path: '/inpatients', label: 'inpatients', anyOf: ['PATIENT_REGISTER', 'BED_MANAGE', 'DISCHARGE_SIGN', 'PACKAGE_ABSORB', 'BILL_CREATE', 'CLAIM_MANAGE'] },   // DEV-051 admissions and transfers; DEV-058 the owner absorbs package overruns; DEV-060 billing makes final bills and records pre-authorisations
  { id: 'ward', path: '/ward', label: 'ward', anyOf: ['BED_MANAGE', 'SETTINGS_MANAGE'] },   // DEV-050 bed board; admins and owners set up wards and beds
  { id: 'lab', path: '/lab', label: 'lab', anyOf: ['LAB_RESULT_UPLOAD', 'LAB_MANAGE'] },   // DEV-033; doctors order and review on their desk
  { id: 'pharmacy', path: '/pharmacy', label: 'pharmacy', anyOf: ['DISPENSE', 'STOCK_ADJUST', 'DRUG_MANAGE'] },   // DEV-034: admins keep the item master
  { id: 'medicines', path: '/medicines', label: 'medicines', anyOf: ['DRUG_MANAGE'] },   // DEV-031
  { id: 'billing', path: '/billing', label: 'billing', anyOf: ['BILL_CREATE', 'PAYMENT_COLLECT', 'BILL_CANCEL'] },   // DEV-040: admins and owners cancel and keep charges
  { id: 'claims', path: '/claims', label: 'claims', anyOf: ['CLAIM_MANAGE'] },
  { id: 'payouts', path: '/payouts', label: 'payouts', anyOf: ['PAYROLL_VIEW', 'PAYOUT_MANAGE'] },   // DEV-075: doctors' payouts
  { id: 'roster', path: '/roster', label: 'roster', anyOf: ['ROSTER_VIEW', 'ROSTER_MANAGE'] },   // DEV-077: duty roster and swaps
  { id: 'attendance', path: '/attendance', label: 'attendance', anyOf: ['ROSTER_VIEW', 'ROSTER_MANAGE'] },   // DEV-078: check in and out from the phone
  { id: 'payroll', path: '/payroll', label: 'payroll', anyOf: ['PAYROLL_VIEW'] },
  { id: 'tally', path: '/tally', label: 'tally', anyOf: ['TALLY_EXPORT'] },   // DEV-082: bills, payments and purchases for Tally
  { id: 'reports', path: '/reports', label: 'dashboard', anyOf: ['REPORTS_VIEW'] },   // DEV-044: the owner dashboard
  { id: 'privacy', path: '/privacy', label: 'privacy', anyOf: ['PRIVACY_MANAGE'] },   // DEV-045: DPDP requests and notice
  { id: 'audit', path: '/audit', label: 'audit', anyOf: ['AUDIT_VIEW'] },
  { id: 'staff', path: '/staff', label: 'staff', anyOf: ['STAFF_MANAGE'] },
  { id: 'setup', path: '/setup', label: 'setup', anyOf: ['SETTINGS_MANAGE'] },   // DEV-020: the setup checklist
  { id: 'settings', path: '/settings', label: 'settings', anyOf: ['SETTINGS_MANAGE'] },   // DEV-026A
  { id: 'ops', path: '/ops', label: 'ops', anyOf: ['OPS_MANAGE'] },
];

export function menuFor(permissions: readonly string[]): MenuItem[] {
  const have = new Set(permissions);
  return MENU.filter((m) => m.anyOf.some((p) => have.has(p)));
}

/** What to show at a path: the item, 'home', 'denied' (a real screen the user may not open) or home for unknown paths. */
export function screenFor(path: string, permissions: readonly string[]): MenuItem | 'home' | 'denied' {
  const item = MENU.find((m) => m.path === path);
  if (!item) return 'home';
  return menuFor(permissions).includes(item) ? item : 'denied';
}
