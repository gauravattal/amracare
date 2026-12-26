// DEV-059 rules for the discharge screen (handbook 9as, EC-34): the fields each discharge type asks for, those needed
// to sign (the server checks again), the documents each prints, and the time typed in IST.
import { ApiProblem } from '../api/client';
import type { DischargeBody, DischargeSummaryType } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

export type DType = DischargeSummaryType;
export type Field = keyof DischargeBody;
export const TYPES: readonly DType[] = ['NORMAL', 'DAMA', 'ABSCONDED', 'DEATH'];

const COMMON: Field[] = ['diagnosis', 'presentingComplaints', 'courseInHospital', 'procedures', 'investigations'];
/** The fields shown for a type, in order. */
export const FIELDS: Record<DType, Field[]> = {
  NORMAL: [...COMMON, 'conditionAtDischarge', 'medicines', 'advice', 'followUp'],
  DAMA: [...COMMON, 'conditionAtDischarge', 'damaReason', 'risksExplained', 'takenBy', 'takenByRelation', 'witness', 'medicines', 'advice'],
  ABSCONDED: ['lastSeenAt', 'noticedBy', 'searchDone', 'informed', 'conditionAtDischarge', 'diagnosis'],
  DEATH: [...COMMON, 'causeImmediate', 'causeAntecedent', 'causeUnderlying', 'otherConditions', 'mannerOfDeath', 'pronouncedBy', 'bodyHandedTo', 'mlc'],
};
/** What signing needs (as the server's Discharges.needed). */
export const NEEDED: Record<DType, Field[]> = {
  NORMAL: ['diagnosis', 'courseInHospital', 'conditionAtDischarge', 'advice'],
  DAMA: ['diagnosis', 'conditionAtDischarge', 'damaReason', 'risksExplained', 'takenBy', 'takenByRelation'],
  ABSCONDED: ['lastSeenAt', 'noticedBy', 'informed'],
  DEATH: ['diagnosis', 'causeImmediate', 'causeUnderlying', 'mannerOfDeath', 'pronouncedBy'],
};
export const SHORT: ReadonlySet<Field> = new Set<Field>(['takenBy', 'takenByRelation', 'witness', 'lastSeenAt', 'noticedBy', 'pronouncedBy', 'bodyHandedTo',
  'causeImmediate', 'causeAntecedent', 'causeUnderlying']);

/** The needed fields still empty. */
export function missing(type: DType, body: DischargeBody): Field[] {
  return NEEDED[type].filter((f) => { const v = body[f]; return v === undefined || v === null || (typeof v === 'string' && v.trim() === ''); });
}

/** "2027-09-06T20:30" typed in IST → an instant; null when not a time. */
export function istToInstant(local: string): string | null {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(local)) return null;
  const d = new Date(`${local}:00+05:30`);
  return Number.isNaN(d.getTime()) ? null : d.toISOString().replace('.000Z', 'Z');
}
/** An instant as "2027-09-06T20:30" in IST, for the time box. */
export function instantToIst(iso: string): string {
  const d = new Date(new Date(iso).getTime() + 330 * 60_000);
  return d.toISOString().slice(0, 16);
}

export const fieldKey = (f: Field) => `dcF_${f}` as Key;
export const typeKey = (x: DType) => `dcType_${x}` as Key;
export const docKey = (k: string) => `dcDoc_${k}` as Key;
export const whenKey = (x: DType) => `dcWhen_${x}` as Key;

const CODES: Record<string, Key> = {
  'discharge-incomplete': 'dcErrIncomplete', 'discharge-changed': 'dcErrChanged', 'admission-closed': 'ipErrClosed',
  'discharge-before-admission': 'dcErrBefore', 'discharge-before-stay': 'dcErrBefore', 'discharge-in-future': 'dcErrFuture',
};
export function dischargeProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('dcErrInput', lang);
  }
  return t('errGeneric', lang);
}
