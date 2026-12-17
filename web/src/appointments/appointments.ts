// DEV-026 Appointments: small rules without React (tested in appointments.test.ts). The server checks everything again.
import { ApiProblem } from '../api/client';
import type { Appointment, WaitlistEntry } from '../api/generated/amracare';
import type { Key, Lang } from '../i18n';
import { t } from '../i18n';

/** "09:45" in India's time from an instant like "2027-01-04T04:15:00Z". */
export function istTime(instant: string): string {
  return new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit', hour12: false })
    .format(new Date(instant));
}

/** What the desk shows for an appointment's state. */
export function appointmentState(a: Appointment): Key {
  if (a.status === 'CANCELLED') return 'statusCANCELLED';
  if (a.status === 'ARRIVED') return a.arrivedOnTime ? 'arrivedOnTime' : 'arrivedLate';
  return 'statusBOOKED';
}

/** Waiting and offered first (in their order), then the rest. */
export function activeFirst(list: readonly WaitlistEntry[]): WaitlistEntry[] {
  const active = list.filter((w) => w.status === 'WAITING' || w.status === 'OFFERED');
  const rest = list.filter((w) => !(w.status === 'WAITING' || w.status === 'OFFERED'));
  return [...active.sort((a, b) => (a.position ?? 0) - (b.position ?? 0)), ...rest];
}

/** Text with {name} placeholders filled in. */
export const fill = (text: string, values: Record<string, string | number>): string =>
  text.replace(/\{(\w+)\}/g, (m, k: string) => (k in values ? String(values[k]) : m));

const CODES: Record<string, Key> = {
  'slot-taken': 'errSlotTaken',
  'already-booked': 'errAlreadyBooked',
  'slot-held': 'errSlotHeld',
  'slot-in-past': 'errSlotPast',
  'offer-expired': 'errOfferExpired',
  'slot-available': 'errSlotAvailable',
  'not-today': 'errNotToday',
  'changed-by-someone-else': 'errStale',
  forbidden: 'errForbidden',
};

export function appointmentProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.problem.detail && lang === 'en') return e.problem.detail;
  }
  return t('errGeneric', lang);
}
