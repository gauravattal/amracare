// DEV-077 duty roster on the screen (handbook 9bb): the week shown, how a duty reads, and the refusals. No React
// (tested in roster.test.ts). A duty belongs to the day its shift starts (EC-51).
import { ApiProblem } from '../api/client';
import type { Duty } from '../api/generated/amracare';
import { fill } from '../appointments/appointments';
import { t, type Key, type Lang } from '../i18n';

/** The Monday of the week a day falls in. */
export function weekStart(isoDay: string): string {
  const d = new Date(`${isoDay}T00:00:00Z`);
  const back = (d.getUTCDay() + 6) % 7;
  d.setUTCDate(d.getUTCDate() - back);
  return d.toISOString().slice(0, 10);
}

export function addDays(isoDay: string, n: number): string {
  const d = new Date(`${isoDay}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}

export function week(monday: string): string[] { return Array.from({ length: 7 }, (_, i) => addDays(monday, i)); }

/** "Mon 6" in the user's language. */
export function dayLabel(isoDay: string, lang: Lang): string {
  const locale = lang === 'mr' ? 'mr-IN' : lang === 'hi' ? 'hi-IN' : 'en-IN';
  return new Intl.DateTimeFormat(locale, { weekday: 'short', day: 'numeric', timeZone: 'UTC' }).format(new Date(`${isoDay}T00:00:00Z`));
}

/** A time of day in India from an instant: "22:00". */
export function istTime(instant: string): string {
  const d = new Date(new Date(instant).getTime() + 5.5 * 3_600_000);
  return d.toISOString().slice(11, 16);
}

/** "N 22:00–07:00 (next day)". */
export function dutyText(d: Pick<Duty, 'shiftCode' | 'startsAt' | 'endsAt' | 'overnight'>, lang: Lang): string {
  return `${d.shiftCode} ${istTime(d.startsAt)}–${istTime(d.endsAt)}${d.overnight ? ` ${t('roNextDay', lang)}` : ''}`;
}

/** "8 h", "7 h 30 min". */
export function hoursText(minutes: number, lang: Lang): string {
  const h = Math.floor(minutes / 60), m = minutes % 60;
  return m ? fill(t('roHoursMinutes', lang), { h: String(h), m: String(m) }) : fill(t('roHours', lang), { h: String(h) });
}

const CODES: Record<string, Key> = {
  'shift-exists': 'roErrShiftExists', 'shift-too-short': 'roErrShort', 'shift-changed': 'roErrStale', 'shift-not-found': 'roErrShift', 'shift-inactive': 'roErrShiftOff',
  'duty-in-past': 'roErrPast', 'staff-not-here': 'roErrStaff', 'duty-cancelled': 'roErrCancelled', 'swap-open': 'roErrSwapOpen', 'bad-range': 'roErrRange',
  'not-on-roster': 'roErrNotStaff', 'not-your-duty': 'roErrNotYours', 'swap-self': 'roErrSelf', 'not-their-duty': 'roErrNotTheirs', 'duty-started': 'roErrStarted',
  'not-asked': 'roErrNotAsked', 'swap-decided': 'roErrDecided', 'not-yours': 'roErrNotYours', 'same-person': 'roErrSamePerson', 'swap-not-accepted': 'roErrNotAccepted',
  'duty-not-found': 'roErrCancelled', 'swap-not-found': 'roErrDecided',
};
const LOCAL: Key[] = ['roErrColleague', 'roErrReason', 'roErrPlan'];

/** The server's message for an overlap names the person and the shift, so it is shown as it is. */
export function rosterProblem(x: unknown, lang: Lang): string {
  if (x instanceof ApiProblem) {
    if (x.status === 403) return t('errForbidden', lang);
    if (x.code === 'roster-overlap') return fill(t('roErrOverlap', lang), { detail: x.problem.detail ?? '' });
    const k = CODES[x.code];
    if (k) return t(k, lang);
  }
  if (x instanceof Error && LOCAL.includes(x.message as Key)) return t(x.message as Key, lang);   // checks made on the screen
  return t('errGeneric', lang);
}
