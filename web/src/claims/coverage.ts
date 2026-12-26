// DEV-070 rules for patients' coverage (handbook 9av). The server decides whether a cover is current against today
// in India; the screen words it, reads amounts in whole rupees and words the refusals.
import { ApiProblem } from '../api/client';
import type { Coverage } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

const CODES: Record<string, Key> = {
  'coverage-exists': 'cvErrExists', 'holder-needed': 'cvErrHolder', 'plan-not-payers': 'errGeneric', 'bad-dates': 'cvErrDates',
  'patient-merged': 'cvErrMerged', 'coverage-not-found': 'cvErrGone', 'payer-off': 'paErrPayerOff', 'plan-off': 'cvErrPlanOff',
  'plan-exists': 'cvErrPlanExists', 'coverage-not-usable': 'cvErrNotUsable', 'preauth-needs-payer': 'paErrStart',
};
export function coverageProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    const k = CODES[x.code];
    if (k) return t(k, lang);
    if (x.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

/** Whole rupees as typed ("5,00,000", "₹ 3000"), or null; empty is allowed and gives undefined. */
export function wholeRupees(typed: string): string | null | undefined {
  const s = typed.replace(/[₹,\s]/g, '');
  if (s === '') return undefined;
  return /^\d{1,9}$/.test(s) ? String(Number(s)) : null;
}

/** One line for a cover: payer, plan, member number, whose, dates and limits. */
export function coverLine(c: Coverage, lang: Lang): string {
  const parts = [c.payerName + (c.planName ? ` · ${c.planName}` : ''), `${t('cvMember', lang)} ${c.memberNumber}`];
  if (c.relation !== 'SELF') parts.push(fill(t('cvOf', lang), { name: c.holderName ?? '', relation: t(`cvRel${c.relation}` as Key, lang) }));
  if (c.validFrom || c.validTo) parts.push(`${c.validFrom ?? '…'} – ${c.validTo ?? '…'}`);
  if (c.sumInsured) parts.push(fill(t('cvSum', lang), { amount: c.sumInsured }));
  if (c.roomRentLimit) parts.push(fill(t('cvRent', lang), { amount: c.roomRentLimit }));
  if (c.copayPercent != null) parts.push(fill(t('cvCopay', lang), { n: String(c.copayPercent) }));
  return parts.join(' · ');
}
