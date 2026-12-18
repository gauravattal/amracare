// DEV-030 clinical notes on the web: the six note fields, form <-> request, how times and states read, and error
// words. No React (tested in notes.test.ts). The server decides what needs a reason (EC-21) and keeps every version.
import { ApiProblem } from '../api/client';
import type { Encounter, EncounterSummary, NoteText } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

export const NOTE_FIELDS = [
  ['chiefComplaint', 'nChief'], ['history', 'nHistory'], ['examination', 'nExam'],
  ['diagnosis', 'nDiagnosis'], ['plan', 'nPlan'], ['followUp', 'nFollowUp'],
] as const satisfies readonly (readonly [keyof NoteText, Key])[];
export type NoteField = (typeof NOTE_FIELDS)[number][0];
export type NoteForm = Record<NoteField, string>;

export const emptyNote = (): NoteForm =>
  ({ chiefComplaint: '', history: '', examination: '', diagnosis: '', plan: '', followUp: '' });

export const formOf = (text?: NoteText): NoteForm => {
  const f = emptyNote();
  for (const [k] of NOTE_FIELDS) f[k] = text?.[k] ?? '';
  return f;
};

/** Trimmed; empty fields are left out (the server stores them as empty). */
export const textOf = (f: NoteForm): NoteText => {
  const out: NoteText = {};
  for (const [k] of NOTE_FIELDS) { const v = f[k].trim(); if (v) out[k] = v; }
  return out;
};

export const isBlank = (f: NoteForm): boolean => NOTE_FIELDS.every(([k]) => !f[k].trim());

export const sameText = (a: NoteText | undefined, f: NoteForm): boolean => {
  const b = textOf(f);
  return NOTE_FIELDS.every(([k]) => (a?.[k] ?? '') === (b[k] ?? ''));
};

export type NoteState = Encounter['state'];
const STATE: Record<NoteState, Key> = { EMPTY: 'nsEmpty', DRAFT: 'nsDraft', SIGNED: 'nsSigned', AMENDED: 'nsAmended' };
export const stateText = (s: NoteState, lang: Lang): string => t(STATE[s], lang);
export const isSigned = (s: NoteState): boolean => s === 'SIGNED' || s === 'AMENDED';

const LOCALE: Record<Lang, string> = { en: 'en-IN', mr: 'mr-IN', hi: 'hi-IN' };
/** A date and time in India time, e.g. "15 Mar 2027, 10:05 am". */
export const whenText = (iso: string, lang: Lang): string =>
  new Date(iso).toLocaleString(LOCALE[lang], { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' });

/** EC-21: how long after the visit a note was signed, only when it was the next day or later (24 hours or more). */
export function lateText(careIso: string, signedIso: string | undefined, lang: Lang): string | null {
  if (!signedIso) return null;
  const hours = Math.floor((Date.parse(signedIso) - Date.parse(careIso)) / 3_600_000);
  return hours >= 24 ? fill(t('nSignedLate', lang), { n: hours }) : null;
}

/** The summary line under a past visit. */
export const visitLine = (v: EncounterSummary, lang: Lang): string =>
  [whenText(v.careStartedAt, lang), v.doctorName, v.diagnosis ?? t('nNoDiagnosis', lang)].join(' · ');

const CODES: Record<string, Key> = {
  'note-empty': 'errNoteEmpty', 'note-changed': 'errNoteChanged', 'reason-required': 'errReasonRequired',
  'amend-must-sign': 'errAmendMustSign', 'note-unchanged': 'errNoteUnchanged', 'token-finished': 'errTokenFinished',
  'encounter-not-found': 'errVisitNotFound', 'token-not-found': 'errVisitNotFound',
};
export function noteProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
  }
  return t('errGeneric', lang);
}
