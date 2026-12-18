// DEV-028 waiting-room display: rules without React (tested in display.test.ts).
import type { BoardLine } from '../api/generated/amracare';
import { t, type Lang } from '../i18n';
import { fill } from '../appointments/appointments';

/** The secret code from a /display/<code> path, or null. */
export function displayCode(path: string): string | null {
  const m = /^\/display\/([A-Za-z0-9_-]{43})\/?$/.exec(path);
  return m ? m[1] : null;
}

/** Calls seen so far: session → when its token was called. */
export type Seen = Map<string, string>;

/**
 * Lines whose token was called since the last board (a new number, or the same number called again). The first
 * board only records what it sees: nothing is announced when the TV is switched on.
 */
export function newCalls(seen: Seen | null, lines: BoardLine[]): { calls: BoardLine[]; seen: Seen } {
  const next: Seen = new Map();
  const calls: BoardLine[] = [];
  for (const l of lines) {
    if (l.nowServing == null || !l.calledAt) continue;
    next.set(l.sessionKey, l.calledAt);
    if (seen && seen.get(l.sessionKey) !== l.calledAt) calls.push(l);
  }
  return { calls, seen: next };
}

/** What is said aloud: "Token number 12, please go to Room 4." (or to the doctor when there is no room). */
export function announcement(l: BoardLine, lang: Lang): string {
  return fill(t('displaySay', lang), { n: l.nowServing ?? '', place: l.room?.trim() || l.doctorName });
}

export const SPEECH_LANG: Record<Lang, string> = { en: 'en-IN', mr: 'mr-IN', hi: 'hi-IN' };

/** "21:05" from the server's local time "2027-01-04T21:05:33". */
export const clockText = (now: string): string => now.slice(11, 16);
