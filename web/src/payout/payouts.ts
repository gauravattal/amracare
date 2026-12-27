// DEV-075 doctors' payouts on the screen (handbook 9az): how a rule reads, the months to offer and the refusals.
// No React (tested in payouts.test.ts).
import { ApiProblem } from '../api/client';
import type { PayoutRule } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

export const METHODS = ['PERCENT', 'FIXED', 'PER_VISIT', 'NONE'] as const;
export type Method = (typeof METHODS)[number];
export const KINDS = ['CONSULTATION', 'PROCEDURE', 'LAB', 'ROOM', 'OTHER'] as const;
export const KIND_KEY: Record<(typeof KINDS)[number], Key> = {
  CONSULTATION: 'poKindCONSULTATION', PROCEDURE: 'poKindPROCEDURE', LAB: 'poKindLAB', ROOM: 'poKindROOM', OTHER: 'poKindOTHER',
};

/** "60% of the line", "₹100 a unit", "₹250 a visit", "Nothing". */
export function ruleText(r: Pick<PayoutRule, 'method' | 'percent' | 'amount'>, lang: Lang): string {
  switch (r.method) {
    case 'PERCENT': return fill(t('poPercentOf', lang), { pct: String(Number(r.percent)) });
    case 'FIXED': return fill(t('poPerUnit', lang), { amount: `₹${r.amount}` });
    case 'PER_VISIT': return fill(t('poPerVisit', lang), { amount: `₹${r.amount}` });
    default: return t('poNothing', lang);
  }
}

/** Who and what a rule is for. */
export function scopeText(r: Pick<PayoutRule, 'doctorName' | 'chargeItemName' | 'chargeKind'>, lang: Lang): string {
  const who = r.doctorName ?? t('poAnyDoctor', lang);
  const what = r.chargeItemName ?? (r.chargeKind ? t(KIND_KEY[r.chargeKind], lang) : t('poAllCharges', lang));
  return `${who} · ${what}`;
}

/** "2027-11" for a day in that month. */
export function monthOf(isoDay: string): string { return isoDay.slice(0, 7); }

/** "November 2027" in the user's language. */
export function monthName(month: string, lang: Lang): string {
  const [y, m] = month.split('-').map(Number);
  const locale = lang === 'mr' ? 'mr-IN' : lang === 'hi' ? 'hi-IN' : 'en-IN';
  return new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(Date.UTC(y, m - 1, 1)));
}

/** A percentage typed as "60" or "12.5" (more than 0, at most 100), or null. */
export function percent(typed: string): string | null {
  const s = typed.replace(/[%\s]/g, '');
  if (!/^\d{1,3}(\.\d{1,2})?$/.test(s) || Number(s) <= 0 || Number(s) > 100) return null;
  return s;
}

const CODES: Record<string, Key> = {
  'rule-scope': 'poErrScope', 'percent-needed': 'poErrPercent', 'amount-needed': 'poErrAmount', 'rule-in-past': 'poErrPast',
  'rule-exists': 'poErrExists', 'doctor-not-found': 'poErrDoctor', 'charge-not-found': 'poErrCharge', 'month-not-over': 'poErrNotOver',
  'payout-changed': 'poErrChanged', 'month-closed': 'poErrClosed', 'bad-month': 'poErrMonth',
  'doctor-changed': 'poErrStale', 'setting-changed': 'poErrStale', 'no-pan-rate-lower': 'poErrNoPanLower', 'bad-rate': 'poErrPercent', 'statement-not-found': 'poErrMonth',
};
export function payoutProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    const k = CODES[x.code];
    if (k) return t(k, lang);
  }
  return t('errGeneric', lang);
}
