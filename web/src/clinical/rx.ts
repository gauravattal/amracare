// DEV-031 prescriptions on the web: the editor's lines, frequency and timing words, and how the safety checks read.
// No React (tested in rx.test.ts). The server runs the checks (PrescriptionChecks) and refuses to sign past a stop.
import { ApiProblem } from '../api/client';
import type { Drug, RxCheckedLine, RxIssue, RxItem, RxItemInput } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

export type Frequency = RxItemInput['frequency'];
export type Timing = NonNullable<RxItemInput['timing']>;
export type DoseUnit = Drug['doseUnit'];

export const FREQUENCIES: readonly Frequency[] = ['OD', 'BD', 'TDS', 'QID', 'HS', 'SOS', 'STAT', 'WEEKLY'];
const FREQ: Record<Frequency, Key> = { OD: 'fOD', BD: 'fBD', TDS: 'fTDS', QID: 'fQID', HS: 'fHS', SOS: 'fSOS', STAT: 'fSTAT', WEEKLY: 'fWEEKLY' };
export const freqText = (f: Frequency, lang: Lang): string => t(FREQ[f], lang);

export const TIMINGS: readonly Timing[] = ['AFTER_FOOD', 'BEFORE_FOOD', 'ANY'];
const TIMING: Record<Timing, Key> = { AFTER_FOOD: 'tAfterFood', BEFORE_FOOD: 'tBeforeFood', ANY: 'tAnyTime' };
export const timingText = (x: Timing, lang: Lang): string => t(TIMING[x], lang);

const UNIT: Record<DoseUnit, Key> = { TABLET: 'uTablet', CAPSULE: 'uCapsule', ML: 'uMl', MG: 'uMg', DROP: 'uDrop', PUFF: 'uPuff',
  SACHET: 'uSachet', APPLICATION: 'uApplication', UNIT: 'uUnit' };
export const unitText = (u: DoseUnit, lang: Lang): string => t(UNIT[u], lang);

/** One line of the editor, as typed. */
export interface RxLine {
  key: string; drugId: string; label: string; unit: DoseUnit;
  dose: string; frequency: Frequency; days: string; timing: Timing; instructions: string; override: string;
}
let n = 0;
export const newLine = (d: Pick<Drug, 'id' | 'label' | 'doseUnit'>): RxLine =>
  ({ key: `l${++n}`, drugId: d.id, label: d.label, unit: d.doseUnit, dose: '', frequency: 'BD', days: '5', timing: 'AFTER_FOOD', instructions: '', override: '' });

export const linesFrom = (items: readonly RxItem[]): RxLine[] => items.map((i) => ({
  key: `l${++n}`, drugId: i.drugId, label: i.drugName, unit: i.doseUnit, dose: String(i.dose), frequency: i.frequency,
  days: i.durationDays == null ? '' : String(i.durationDays), timing: i.timing, instructions: i.instructions ?? '', override: i.overrideReason ?? '',
}));

const num = (s: string): number => Number(s.trim().replace(',', '.'));

/** The first problem with a line, as a word key, or null. */
export function lineError(l: RxLine): Key | null {
  const d = num(l.dose);
  if (!l.dose.trim() || !Number.isFinite(d) || d <= 0 || d > 9_999_999) return 'errRxDose';
  if (l.days.trim()) {
    const days = num(l.days);
    if (!Number.isInteger(days) || days < 1 || days > 365) return 'errRxDays';
  }
  return null;
}

export const toInputs = (lines: readonly RxLine[]): RxItemInput[] => lines.map((l) => ({
  drugId: l.drugId, dose: num(l.dose), frequency: l.frequency, durationDays: l.days.trim() ? num(l.days) : undefined, timing: l.timing,
  instructions: l.instructions.trim() || undefined, overrideReason: l.override.trim() || undefined,
}));

const ISSUE: Record<RxIssue['code'], Key> = {
  ALLERGY_INGREDIENT: 'iAllergyIngredient', ALLERGY_CLASS: 'iAllergyClass', DOSE_ABOVE_RANGE: 'iDoseAboveRange',
  DOSE_ABOVE_MAX: 'iDoseAboveMax', DOSE_BELOW_RANGE: 'iDoseBelowRange', WEIGHT_MISSING: 'iWeightMissing',
  DUPLICATE_IN_PRESCRIPTION: 'iDuplicateHere', DUPLICATE_ACTIVE: 'iDuplicateActive',
};
export const issueText = (i: RxIssue, lang: Lang): string => fill(t(ISSUE[i.code], lang), {
  subject: i.subject ?? '', doctor: i.otherDoctor ?? '', daily: i.dailyMg ?? '', limit: i.limitMg ?? '',
});
export const isStop = (i: RxIssue): boolean => i.severity === 'STOP';

/** Lines whose hard stop has no reason yet (the server refuses to sign them). */
export const unresolved = (lines: readonly RxLine[], checked: readonly RxCheckedLine[] | undefined): number[] =>
  (checked ?? []).flatMap((c, i) => (c.issues.some(isStop) && !lines[i]?.override.trim() ? [i] : []));

/** "1 tablet · Twice a day (BD) · 5 days · After food" */
export function doseLine(i: Pick<RxItem, 'dose' | 'doseUnit' | 'frequency' | 'durationDays' | 'timing'>, lang: Lang): string {
  const parts = [`${i.dose} ${unitText(i.doseUnit, lang)}`, freqText(i.frequency, lang)];
  parts.push(i.durationDays == null ? t('rxUntilTold', lang) : fill(t('rxDays', lang), { n: i.durationDays }));
  if (i.timing !== 'ANY') parts.push(timingText(i.timing, lang));
  return parts.join(' · ');
}

const MESSAGE: Record<string, Key> = {
  queued: 'msQueued', sent: 'msSent', delivered: 'msDelivered', read: 'msRead', failed: 'msFailed',
  skipped_no_app: 'msNoApp', skipped_opt_out: 'msOptOut', skipped_throttled: 'msHeld',
};
/** DEV-032: a message's status in plain words; unknown statuses are shown as they are. */
export const messageStatusText = (status: string | undefined, lang: Lang): string =>
  status == null ? '' : MESSAGE[status] ? t(MESSAGE[status], lang) : status;

const CODES: Record<string, Key> = {
  'no-phone': 'errNoPhone', 'prescription-not-signed': 'errRxNotSigned', 'prescription-not-found': 'rxNone',
  'override-required': 'errOverrideRequired', 'prescription-changed': 'errRxChanged', 'reason-required': 'errReasonRequired',
  'amend-must-sign': 'errRxMustSign', 'prescription-unchanged': 'errNoteUnchanged', 'drug-inactive': 'errDrugInactive',
  'drug-not-found': 'errDrugNotFound', 'drug-exists': 'errDrugExists', 'drug-changed': 'errDrugChanged',
  'child-range-incomplete': 'errChildRange', 'child-range-order': 'errChildRangeOrder', 'encounter-not-found': 'errVisitNotFound',
};
export function rxProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('errRxInput', lang);
  }
  return t('errGeneric', lang);
}

/** "a, b , ,c" → ["a", "b", "c"] */
export const splitList = (s: string): string[] => s.split(/[,;\n]/).map((x) => x.trim()).filter(Boolean);
