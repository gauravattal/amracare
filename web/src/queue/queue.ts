// DEV-027 OPD queue: rules and the live stream, without React (tested in queue.test.ts). The server checks everything again.
import { ApiProblem, streamEvents } from '../api/client';
import type { Token } from '../api/generated/amracare';
import type { Key, Lang } from '../i18n';
import { t } from '../i18n';

const CODES: Record<string, Key> = {
  'queue-changed': 'errQueueChanged',
  'queue-empty': 'errQueueEmpty',
  'nothing-to-undo': 'errNothingToUndo',
  'token-not-found': 'errTokenNotFound',
  'token-not-waiting': 'errTokenNotWaiting',
  'token-number-used': 'errTokenNumberUsed',
  'already-in-queue': 'errAlreadyInQueue',
  'not-called': 'errNotCalled',
  'cannot-move': 'errCannotMove',
  'session-ended': 'qClosedsession-ended',
  'session-closed': 'qClosedsession-closed',
  'not-yet-open': 'qClosednot-yet-open',
  'queue-moved': 'qClosedqueue-moved',
  'move-target-closed': 'errMoveTargetClosed',
  'move-target-invalid': 'errMoveTargetClosed',
  'same-session': 'errMoveTargetClosed',
  'numbers-used-up': 'errNumbersUsedUp',
  'patient-merged': 'errPatientMerged',
  forbidden: 'errForbidden',
};

export function queueProblem(e: unknown, lang: Lang): string {
  if (e instanceof ApiProblem) {
    if (e.status === 403) return t('errForbidden', lang);
    const k = CODES[e.code];
    if (k) return t(k, lang);
    if (e.problem.detail && lang === 'en') return e.problem.detail;
  }
  return t('errGeneric', lang);
}

/** The tag a waiting token shows: emergency, booked (with the slot time), put back after a missed turn, or walk-in. */
export function tokenTag(tok: Pick<Token, 'kind' | 'recalled' | 'slotStart'>, lang: Lang): string {
  const base = tok.kind === 'EMERGENCY' ? t('kindEMERGENCY', lang)
    : tok.kind === 'BOOKED' ? `${t('kindBOOKED', lang)}${tok.slotStart ? ` ${tok.slotStart.slice(11, 16)}` : ''}` : t('kindWALK_IN', lang);
  return tok.recalled ? `${base} · ${t('putBackTag', lang)}` : base;
}

/** A whole token number between 1 and 9999, or null. */
export function tokenNumber(text: string): number | null {
  const n = Number(text.trim());
  return Number.isInteger(n) && n >= 1 && n <= 9999 ? n : null;
}

/**
 * Keeps a live stream open for one session and calls onVersion with every queue version the server announces.
 * Reconnects after a dropped or ended stream (the server ends it every 10 minutes); stop() closes it.
 */
export function subscribeQueue(sessionKey: string, onVersion: (v: number) => void,
  opts: { retryMs?: number; stream?: typeof streamEvents } = {}): { stop: () => void } {
  const stream = opts.stream ?? streamEvents;
  const retry = opts.retryMs ?? 3000;
  const ctrl = new AbortController();
  let stopped = false;
  const run = async (): Promise<void> => {
    while (!stopped) {
      try {
        await stream(`/api/queue/events?sessionKey=${encodeURIComponent(sessionKey)}`, (event, data) => {
          if (event !== 'queue') return;
          try { const v = (JSON.parse(data) as { version?: unknown }).version; if (typeof v === 'number') onVersion(v); } catch { /* ignore */ }
        }, ctrl.signal);
      } catch (e) {
        if (stopped) return;
        if (e instanceof ApiProblem && (e.status === 401 || e.status === 403)) return;   // no point retrying
      }
      if (!stopped) await new Promise((r) => setTimeout(r, retry));
    }
  };
  void run();
  return { stop: () => { stopped = true; ctrl.abort(); } };
}

/** "21:00" of a local date-time like "2027-01-04T21:00:00". */
export const hm = (dt: string): string => dt.slice(11, 16);

/** India's date and time now as "2027-01-04T21:05" (compares with the server's local date-times as text). */
export function istNow(at: Date = new Date()): string {
  const p = Object.fromEntries(new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false,
  }).formatToParts(at).map((x) => [x.type, x.value]));
  return `${p.year}-${p.month}-${p.day}T${p.hour === '24' ? '00' : p.hour}:${p.minute}`;
}
