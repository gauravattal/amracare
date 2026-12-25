// DEV-050 wards and beds on the web (handbook 9aj): reading bed codes typed as ranges, how a bed's state reads,
// error words. No React (tested in beds.test.ts). The server decides every state.
import { ApiProblem } from '../api/client';
import type { BedBoardState as BoardState } from '../api/generated/amracare';
import { t, type Key, type Lang } from '../i18n';

/** "B1-B4, ICU-1" → B1, B2, B3, B4, ICU-1. Null when something cannot be read, or more than 60 beds. */
export function parseBedCodes(text: string): string[] | null {
  const out: string[] = [];
  for (const raw of text.split(/[\s,]+/).filter(Boolean)) {
    const range = /^([A-Za-z-]*)(\d+)-\1?(\d+)$/.exec(raw);
    if (range) {
      const [, prefix, a, b] = range;
      const from = Number(a), to = Number(b);
      if (to < from || to - from > 59) return null;
      for (let i = from; i <= to; i++) out.push(`${prefix}${String(i).padStart(a.length, '0')}`.toUpperCase());
    } else if (/^[A-Za-z0-9-]{1,12}$/.test(raw)) out.push(raw.toUpperCase());
    else return null;
  }
  if (out.length === 0 || out.length > 60 || out.some((c) => c.length > 12)) return null;
  return new Set(out).size === out.length ? out : null;
}

export const STATE_KEY: Record<BoardState, Key> = {
  FREE: 'wbFree', OCCUPIED: 'wbOccupied', DISCHARGE_DUE: 'wbDischargeDue', CLEANING: 'wbCleaning', BLOCKED: 'wbBlocked',
};

/** The board's order: what needs a hand first. */
export const STATE_ORDER: readonly BoardState[] = ['DISCHARGE_DUE', 'CLEANING', 'FREE', 'OCCUPIED', 'BLOCKED'];

const CODES: Record<string, Key> = {
  'bed-charge-not-room': 'wbErrNotRoom', 'bed-class-exists': 'wbErrClassExists', 'bed-class-in-use': 'wbErrClassInUse', 'bed-class-off': 'wbErrClassOff',
  'ward-exists': 'wbErrWardExists', 'ward-in-use': 'wbErrWardInUse', 'ward-off': 'wbErrWardOff', 'bed-exists': 'wbErrBedExists',
  'bed-code-repeated': 'wbErrCodes', 'bed-in-use': 'wbErrBedInUse', 'bed-block-reason': 'wbErrReason', 'bed-move-not-allowed': 'wbErrMove',
  'task-done': 'wbErrTaskDone', 'bed-changed': 'wbErrChanged', 'ward-changed': 'wbErrChanged', 'bed-class-changed': 'wbErrChanged',
};

export function bedProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
  }
  return t('errGeneric', lang);
}
