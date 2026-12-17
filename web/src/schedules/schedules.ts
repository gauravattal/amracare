// DEV-025 Doctor schedules: small rules without React, tested in schedules.test.ts. The server checks everything again.
import { ApiProblem } from '../api/client';
import type { Key, Lang } from '../i18n';
import { t } from '../i18n';

const LOCALE: Record<Lang, string> = { en: 'en-IN', mr: 'mr-IN', hi: 'hi-IN' };

/** Today in India as yyyy-mm-dd (the hospital's day, whatever the computer's clock zone). */
export function todayIst(now = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
}

/** yyyy-mm-dd plus n days (calendar arithmetic, no time zones involved). */
export function addDays(date: string, n: number): string {
  const [y, m, d] = date.split('-').map(Number);
  const x = new Date(Date.UTC(y, m - 1, d + n));
  return x.toISOString().slice(0, 10);
}

/** "Thursday, 17 December 2026" in the screen's language. */
export function longDate(date: string, lang: Lang): string {
  const [y, m, d] = date.split('-').map(Number);
  return new Intl.DateTimeFormat(LOCALE[lang], { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' })
    .format(new Date(Date.UTC(y, m - 1, d)));
}

/** "17 Dec" */
export function shortDate(date: string, lang: Lang): string {
  const [y, m, d] = date.split('-').map(Number);
  return new Intl.DateTimeFormat(LOCALE[lang], { day: 'numeric', month: 'short', timeZone: 'UTC' }).format(new Date(Date.UTC(y, m - 1, d)));
}

/** ISO weekday 1 (Monday) … 7 (Sunday) by name. */
export function weekdayName(weekday: number, lang: Lang): string {
  return new Intl.DateTimeFormat(LOCALE[lang], { weekday: 'long', timeZone: 'UTC' }).format(new Date(Date.UTC(2027, 0, 3 + weekday)));
}
export const WEEKDAYS = [1, 2, 3, 4, 5, 6, 7] as const;

/** "10:00" from "10:00:00", "2027-01-04T10:00:00" or "10:00". */
export function hhmm(time: string): string {
  const m = time.match(/(\d{2}:\d{2})(:\d{2})?$/) ?? time.match(/T(\d{2}:\d{2})/);
  return m ? m[1] : time;
}

/** "21:00–01:00 (next day)" for a session or a timetable entry whose end is not after its start. */
export function timeRange(start: string, end: string, lang: Lang, endDate?: string, startDate?: string): string {
  const s = hhmm(start), e = hhmm(end);
  const pastMidnight = endDate && startDate ? endDate > startDate : e <= s;
  return `${s}–${e}${pastMidnight ? ` ${t('nextDayMark', lang)}` : ''}`;
}

/** The date part of "2027-01-04T21:00:00". */
export const datePart = (dt: string): string => dt.slice(0, 10);

const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;
export interface HoursForm { start: string; end: string; slotMinutes: string }

/** First problem with a time range and minutes per patient, or null. */
export function hoursError(f: HoursForm): Key | null {
  if (!TIME.test(f.start) || !TIME.test(f.end)) return 'errTimes';
  if (f.start === f.end) return 'errSameTimes';
  if (f.slotMinutes !== '' && !(Number.isInteger(Number(f.slotMinutes)) && Number(f.slotMinutes) >= 3 && Number(f.slotMinutes) <= 120)) return 'errSlotMinutes';
  return null;
}

export function datesError(from: string, to: string): Key | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(from) || !/^\d{4}-\d{2}-\d{2}$/.test(to) || to < from) return 'errDates';
  return null;
}

/** "HH:mm" → "HH:mm:00" as the server's time fields expect. */
export const toTime = (hm: string): string => (hm.length === 5 ? `${hm}:00` : hm);
export const optionalInt = (s: string): number | undefined => (s.trim() === '' ? undefined : Number(s));

const CODES: Record<string, Key> = {
  'schedule-overlap': 'errOverlap',
  'date-in-past': 'errPast',
  'doctor-on-leave': 'errOnLeave',
  'leave-overlaps': 'errLeaveOverlaps',
  'already-changed': 'errAlreadyChanged',
  'changed-by-someone-else': 'errStale',
  forbidden: 'errForbidden',
};

/** A translated message for an API error; the server's English detail for codes we do not know. */
export function scheduleProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.problem.detail && lang === 'en') return e.problem.detail;
  }
  return t('errGeneric', lang);
}
