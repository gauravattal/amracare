// DEV-045 (handbook 9ac): pure helpers for the privacy screens.
import type { Key } from '../i18n';

export const KINDS = ['ACCESS', 'CORRECTION', 'ERASURE', 'GRIEVANCE', 'NOMINEE'] as const;
export type Kind = (typeof KINDS)[number];
export const KIND_KEY: Record<Kind, Key> = {
  ACCESS: 'pvKindAccess', CORRECTION: 'pvKindCorrection', ERASURE: 'pvKindErasure', GRIEVANCE: 'pvKindGrievance', NOMINEE: 'pvKindNominee',
};
export const PURPOSE_KEY: Record<'CARE' | 'MESSAGES' | 'OFFERS', Key> = { CARE: 'pvCare', MESSAGES: 'pvMessages', OFFERS: 'pvOffers' };
export const STATE_KEY: Record<string, Key> = {
  GIVEN: 'pvStateGiven', WITHDRAWN: 'pvStateWithdrawn', NONE: 'pvStateNone', DEFAULT: 'pvStateDefault',
};

/** How soon a request is due: overdue, due today, or in n days (90 days from receipt, Rule 14). */
export function due(daysLeft: number, status: string): { key: Key; n: number; urgent: boolean } {
  if (status !== 'OPEN') return { key: 'pvAnswered', n: 0, urgent: false };
  if (daysLeft < 0) return { key: 'pvOverdue', n: -daysLeft, urgent: true };
  if (daysLeft === 0) return { key: 'pvDueToday', n: 0, urgent: true };
  return { key: 'pvDueIn', n: daysLeft, urgent: daysLeft <= 14 };
}

/** Placeholders left in a notice ({hospital}, {officer} …) that must be filled before publishing. */
export function placeholders(text: string): string[] {
  return [...new Set(text.match(/\{(hospital|officer|phone|email|website|recordYears|billYears|processors)\}/g) ?? [])];
}

/** An Indian mobile number as the API wants it (+91 and ten digits starting 6–9), or null. */
export function mobile(input: string): string | null {
  const d = input.replace(/[\s-]/g, '').replace(/^\+?91(?=\d{10}$)/, '').replace(/^0(?=\d{10}$)/, '');
  return /^[6-9]\d{9}$/.test(d) ? `+91${d}` : null;
}
