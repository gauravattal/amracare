// DEV-051 admissions on the web (handbook 9ak): free beds to choose from, days in hospital, IST dates and times, error
// words. No React (tested in admissions.test.ts). The server decides who goes where.
import { ApiProblem } from '../api/client';
import type { BedBoard } from '../api/generated/amracare';
import { todayIst } from '../schedules/schedules';
import { t, type Key, type Lang } from '../i18n';

export interface BedOption { id: string; label: string; ward: string }

/** Every free bed at the branch, ward by ward, as "B1 · General · ₹1500.00". */
export function freeBeds(board: BedBoard | null, perDay: string): BedOption[] {
  if (!board) return [];
  return board.wards.filter((w) => w.active).flatMap((w) => w.beds.filter((b) => b.active && b.status === 'FREE')
    .map((b) => ({ id: b.id, ward: w.name, label: `${b.code} · ${b.bedClassName} · ₹${b.dailyRate}/${perDay}` })));
}

/** The IST calendar date of an instant: "2027-03-08". */
export function istDate(iso: string): string { return todayIst(new Date(iso)); }

/** "8 Mar, 09:05" in IST. */
export function istDateTime(iso: string, lang: Lang): string {
  return new Intl.DateTimeFormat(lang === 'en' ? 'en-IN' : `${lang}-IN`, { timeZone: 'Asia/Kolkata', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', hour12: false })
    .format(new Date(iso));
}

/** Hospital day count as staff say it: the admission day is day 1. */
export function dayOfStay(admittedAt: string, today = todayIst()): number {
  const a = Date.parse(`${istDate(admittedAt)}T00:00:00Z`), b = Date.parse(`${today}T00:00:00Z`);
  return Math.max(1, Math.round((b - a) / 86_400_000) + 1);
}

const CODES: Record<string, Key> = {
  'bed-taken': 'ipErrBedTaken', 'bed-cleaning': 'ipErrBedCleaning', 'bed-blocked': 'ipErrBedBlocked', 'bed-off': 'ipErrBedOff',
  'patient-already-admitted': 'ipErrAlready', 'patient-merged': 'ipErrMerged', 'transfer-same-bed': 'ipErrSameBed', 'admission-changed': 'wbErrChanged',
  'admission-closed': 'ipErrClosed', 'discharge-in-past': 'ipErrPast', 'discharge-too-far': 'ipErrFar', 'discharge-before-admission': 'ipErrPast',
  'doctor-inactive': 'ipErrDoctor', 'series-not-set-up': 'ipErrSeries',
};

/** The server's own sentence where it names the bed or patient (bed-taken, patient-already-admitted), else our words. */
export function admissionProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    if (lang === 'en' && (e.code === 'bed-taken' || e.code === 'patient-already-admitted' || e.code === 'bed-cleaning') && e.problem.detail) return e.problem.detail;
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('ipErrInput', lang);
  }
  return t('errGeneric', lang);
}
