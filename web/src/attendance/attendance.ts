// DEV-078 attendance on the screen (handbook 9bc): times, the supervisor's end time, and the refusals. No React
// (tested in attendance.test.ts). The phone's camera and location are used through the browser (the staff web app).
import { ApiProblem } from '../api/client';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

/** "06:55" in India from an instant. */
export function istClock(instant: string): string {
  return new Date(new Date(instant).getTime() + 5.5 * 3_600_000).toISOString().slice(11, 16);
}

/** "2028-04-03T15:10" (India, as typed in a datetime-local field) to an instant. */
export function istInstant(local: string): string | null {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(local)) return null;
  return new Date(Date.parse(`${local}:00+05:30`)).toISOString();
}

/** "8 h 15 min". */
export function worked(minutes: number, lang: Lang): string {
  const h = Math.floor(minutes / 60), m = minutes % 60;
  return m ? fill(t('roHoursMinutes', lang), { h: String(h), m: String(m) }) : fill(t('roHours', lang), { h: String(h) });
}

/** An id for one punch, kept across retries so a punch sent twice is saved once. */
export function newPunchId(): string {
  const b = new Uint8Array(9);
  crypto.getRandomValues(b);
  return `pu${Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('')}`;
}

const CODES: Record<string, Key> = {
  'place-not-set': 'atErrPlace', 'location-poor': 'atErrPoor', 'outside-branch': 'atErrOutside', 'selfie-needed': 'atErrSelfie', 'selfie-type': 'atErrSelfieType',
  'selfie-size': 'atErrSelfieSize', 'already-in': 'atErrAlreadyIn', 'not-in': 'atErrNotIn', 'flagged-ask-supervisor': 'atErrFlagged', 'not-on-roster': 'roErrNotStaff',
  'not-flagged': 'atErrNotFlagged', 'own-attendance': 'atErrOwn', 'bad-end': 'atErrEnd', 'setting-changed': 'roErrStale', 'bad-location': 'atErrNoLocation',
  'selfie-not-found': 'atErrSelfieGone',
};
const LOCAL: Key[] = ['atErrNoLocation', 'atErrSelfie', 'atErrEnd', 'roErrReason'];

export function attendanceProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    if (x.code === 'outside-branch' || x.code === 'location-poor') return `${t(CODES[x.code], lang)} (${x.problem.detail ?? ''})`;
    const k = CODES[x.code];
    if (k) return t(k, lang);
  }
  if (x instanceof Error && LOCAL.includes(x.message as Key)) return t(x.message as Key, lang);
  return t('errGeneric', lang);
}
