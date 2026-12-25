// DEV-053 the medicine round on the web (handbook 9am): IST times, slot words, which slots a nurse can record now,
// the vitals chart's points, error words. No React (tested in round.test.ts). The server checks the wristband.
import { ApiProblem } from '../api/client';
import type { DoseSlotState as SlotState, MedOrderFrequency as MedFrequency, Reading } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

/** "14:00" in IST. */
export function istTime(iso: string): string {
  return new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Kolkata', hour: '2-digit', minute: '2-digit', hour12: false }).format(new Date(iso));
}

export const SLOT_KEY: Record<SlotState, Key> = { UPCOMING: 'mrUpcoming', DUE: 'mrDue', OVERDUE: 'mrOverdue', RECORDED: 'mrRecorded' };
export const FREQ_KEY: Record<MedFrequency, Key> = {
  OD: 'mrFreqOD', BD: 'mrFreqBD', TDS: 'mrFreqTDS', QID: 'mrFreqQID', HS: 'mrFreqHS', Q4H: 'mrFreqQ4H', Q6H: 'mrFreqQ6H', Q8H: 'mrFreqQ8H', STAT: 'mrFreqSTAT', SOS: 'mrFreqSOS',
};

/** A slot can be recorded once it is due or overdue (the server also allows an hour early: that is DUE). */
export const recordable = (s: SlotState) => s === 'DUE' || s === 'OVERDUE';

/** Day before or after an ISO date. */
export function shiftDay(day: string, by: number): string {
  const d = new Date(`${day}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + by);
  return d.toISOString().slice(0, 10);
}

export interface ChartPoint { at: string; value: number }
/** One measure's points since the admission, oldest first, voided readings left out. */
export function series(readings: Reading[], since: string, pick: (r: Reading) => number | undefined | null): ChartPoint[] {
  return readings.filter((r) => !r.voidedAt && r.recordedAt >= since)
    .map((r) => ({ at: r.recordedAt, value: pick(r) }))
    .filter((p): p is ChartPoint => typeof p.value === 'number')
    .sort((a, b) => a.at.localeCompare(b.at));
}

/** Points scaled into a w×h box for an SVG polyline, with some room above and below. */
export function polyline(points: ChartPoint[], w: number, h: number): string {
  if (points.length === 0) return '';
  const vs = points.map((p) => p.value), lo = Math.min(...vs), hi = Math.max(...vs), span = hi - lo || 1;
  return points.map((p, i) => {
    const x = points.length === 1 ? w / 2 : (i / (points.length - 1)) * w;
    const y = h - 4 - ((p.value - lo) / span) * (h - 8);
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  }).join(' ');
}

const CODES: Record<string, Key> = {
  'wristband-needed': 'mrErrScan', 'dose-recorded': 'mrErrRecorded', 'dose-too-early': 'mrErrEarly', 'dose-not-scheduled': 'mrErrSlot',
  'dose-note-needed': 'mrErrNote', 'order-not-active': 'mrErrStopped', 'order-start-past': 'mrErrStart', 'order-start-far': 'mrErrStart', 'admission-closed': 'ipErrClosed',
};

/** A wrong wristband is the most important refusal: in English the server's sentence names both patients. */
export function roundProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    if (e.code === 'wristband-mismatch') return lang === 'en' && e.problem.detail ? e.problem.detail : t('mrErrWrongBand', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.status === 400) return t('mrErrInput', lang);
  }
  return t('errGeneric', lang);
}
