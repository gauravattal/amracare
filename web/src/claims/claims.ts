// DEV-073 the claim tracker's rules for the screen (handbook 9ax). The server decides; these only choose which forms
// to show for a claim's state, check typed amounts and word the refusals. No React (tested in claims.test.ts).
import { ApiProblem } from '../api/client';
import type { Claim, ClaimStatus, Receivables } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

export type Action = 'submit' | 'query' | 'answer' | 'enhance' | 'settle' | 'reject' | 'appeal' | 'toPatient' | 'writeOff' | 'decide';

export const STATUS_KEY: Record<ClaimStatus, Key> = {
  TO_SUBMIT: 'clStToSubmit', SUBMITTED: 'clStSubmitted', QUERY: 'clStQuery', PARTLY_SETTLED: 'clStPartly', REJECTED: 'clStRejected', CLOSED: 'clStClosed',
};
export const REJECT_REASONS = ['NOT_COVERED', 'WAITING_PERIOD', 'PRE_EXISTING', 'POLICY_LAPSED', 'DOCUMENTS_INCOMPLETE', 'NON_DISCLOSURE', 'LATE_INTIMATION', 'OTHER'] as const;
export const DEDUCTION_REASONS = ['TDS', 'NON_PAYABLE_ITEMS', 'ROOM_RENT_LIMIT', 'COPAY', 'PROPORTIONATE', 'TARIFF_DIFFERENCE', 'OTHER'] as const;
export const reasonKey = (r: string): Key => `clR_${r}` as Key;
export const deductionKey = (r: string): Key => `clD_${r}` as Key;

/** The open query's id: a QUERY event that is not closed. */
export function openQuery(c: Claim): string | null {
  return c.events.find((e) => e.kind === 'QUERY' && !e.closed)?.id ?? null;
}
/** The write-off waiting for a decision. */
export function waitingWriteOff(c: Claim): string | null {
  return c.events.find((e) => e.kind === 'WRITE_OFF_ASKED' && !e.closed)?.id ?? null;
}

/** The forms that fit the claim's state, in the order a clerk meets them. */
export function actionsFor(c: Claim, canWriteOff: boolean): Action[] {
  const owes = Number(c.outstanding) > 0;
  const waiting = waitingWriteOff(c) !== null;
  switch (c.status) {
    case 'TO_SUBMIT': return ['submit'];
    case 'SUBMITTED': return ['query', 'settle', 'enhance', 'reject'];
    case 'QUERY': return openQuery(c) ? ['answer', 'enhance', 'reject'] : ['enhance', 'reject'];
    case 'PARTLY_SETTLED':
    case 'REJECTED': {
      const a: Action[] = c.status === 'PARTLY_SETTLED' ? ['settle', 'query'] : ['appeal'];
      if (waiting) return canWriteOff ? ['decide', ...a] : a;
      return owes ? [...a, 'toPatient', 'writeOff'] : a;
    }
    default: return [];
  }
}

/** Rupees typed by a clerk ("4,500", "₹350.50") as the API's "4500.00"-style string, or null. Zero is allowed when zeroOk. */
export function rupees(typed: string, zeroOk = false): string | null {
  const s = typed.replace(/[₹,\s]/g, '');
  if (!/^\d{1,9}(\.\d{1,2})?$/.test(s)) return null;
  if (!zeroOk && Number(s) <= 0) return null;
  return s;
}

/** The sum of deduction lines in paise, or null when a line is not money. */
export function deductionTotal(lines: { amount: string }[]): number | null {
  let p = 0;
  for (const l of lines) {
    const r = rupees(l.amount);
    if (r === null) return null;
    p += Math.round(Number(r) * 100);
  }
  return p;
}

/** "Due in 3 days", "Due today", "2 days late". */
export function dueText(daysLeft: number, lang: Lang): string {
  if (daysLeft === 0) return t('clDueToday', lang);
  if (daysLeft < 0) return t('clDueLate', lang).replace('{n}', String(-daysLeft));
  return t('clDueIn', lang).replace('{n}', String(daysLeft));
}

const CODES: Record<string, Key> = {
  'claim-exists': 'clErrExists', 'claim-not-submitted': 'clErrNotSubmitted', 'claim-submitted': 'clErrSubmitted', 'query-open': 'clErrQueryOpen',
  'claim-rejected': 'clErrRejected', 'claim-closed': 'clErrClosed', 'claim-wrong-step': 'clErrStep', 'claim-settled': 'clErrSettled',
  'bad-due': 'clErrDue', 'date-in-future': 'clErrFuture', 'enhance-too-much': 'clErrEnhanceMuch', 'enhance-not-more': 'clErrEnhanceMore',
  'settle-too-much': 'clErrSettleMuch', 'settle-nothing': 'clErrSettleNothing', 'shortfall-too-much': 'clErrShortfall', 'write-off-waiting': 'clErrWaiting',
  'write-off-not-waiting': 'clErrStep', 'same-person': 'clErrSamePerson', 'note-needed': 'clErrNote', 'query-not-open': 'clErrStep',
  'file-type': 'clErrFileType', 'file-size': 'clErrFileSize', 'bill-not-final': 'clErrNotFinal', 'no-payer-share': 'clErrNoShare',
  'setting-changed': 'clErrChanged', 'bad-phone': 'clErrPhone', 'name-needed': 'clErrName', 'bad-name': 'clErrName', 'claim-not-found': 'clErrNotFound',
};
export function claimProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    const k = CODES[x.code];
    if (k) return t(k, lang);
    if (x.status === 400) return t('clErrInput', lang);
  }
  return t('errGeneric', lang);
}

// DEV-074 receivables by payer and age
export const AGE_COLUMNS = [
  ['notSent', 'clAgeNotSent'], ['d0to30', 'clAge0'], ['d31to60', 'clAge31'], ['d61to90', 'clAge61'], ['d91to180', 'clAge91'], ['over180', 'clAge180'],
] as const satisfies readonly (readonly [string, Key])[];
export const BUCKET_KEY: Record<string, Key> = {
  NOT_SENT: 'clAgeNotSent', D0_30: 'clAge0', D31_60: 'clAge31', D61_90: 'clAge61', D91_180: 'clAge91', OVER_180: 'clAge180',
};

/** One CSV cell: quoted, and a leading = + - @ made harmless for spreadsheets. */
function cell(v: string | number): string {
  let s = String(v);
  if (/^[=+\-@\t\r]/.test(s) && !/^-?\d+(\.\d+)?$/.test(s)) s = `'${s}`;
  return `"${s.replace(/"/g, '""')}"`;
}

/** The report as CSV: the payer table with its total, then each claim. */
export function receivablesCsv(r: Receivables, lang: Lang): string {
  const head = [t('clPayer', lang), t('clCount', lang), ...AGE_COLUMNS.map(([, k]) => t(k, lang)), t('clTotal', lang)];
  const line = (name: string, x: Receivables['total']) => [name, x.claims, ...AGE_COLUMNS.map(([f]) => x[f]), x.total];
  const rows: (string | number)[][] = [[`${t('clReceivables', lang)} ${r.asOf}`], head, ...r.payers.map((p) => line(p.payerName, p)), line(t('clTotal', lang), r.total), [],
    [t('clPayer', lang), t('clPatient', lang), t('clBill', lang), t('clNumber', lang), t('clSentOn', lang), t('clAgeDays', lang), t('clAge', lang), t('clOutstanding', lang)],
    ...r.claims.map((c) => [c.payerName, c.patientName, c.billNumber, c.claimNumber ?? '', c.sentOn ?? '', c.ageDays ?? '', t(BUCKET_KEY[c.bucket], lang), c.outstanding])];
  return rows.map((x) => x.map(cell).join(',')).join('\r\n') + '\r\n';
}
