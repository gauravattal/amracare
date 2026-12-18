import { describe, expect, it } from 'vitest';
import type { BoardLine } from '../api/generated/amracare';
import { announcement, clockText, displayCode, newCalls } from './display';

const line = (key: string, now: number | undefined, at: string | undefined, room = 'Room 4'): BoardLine => ({
  sessionKey: key, doctorName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine', room, start: '2027-01-04T10:00:00',
  end: '2027-01-04T13:00:00', nowServing: now, calledAt: at, next: [], waitingCount: 0, closed: false,
});

describe('waiting-room display', () => {
  it('reads the code from the path', () => {
    const code = 'a'.repeat(43);
    expect(displayCode(`/display/${code}`)).toBe(code);
    expect(displayCode(`/display/${code}/`)).toBe(code);
    for (const bad of ['/display/short', `/display/${code}x`, '/reception', `/x/display/${code}`]) expect(displayCode(bad)).toBeNull();
  });
  it('announces only calls made after the TV started, including the same number called again', () => {
    const first = newCalls(null, [line('a', 1, 't1'), line('b', undefined, undefined)]);
    expect(first.calls).toEqual([]);
    const second = newCalls(first.seen, [line('a', 2, 't2'), line('b', 7, 't3')]);
    expect(second.calls.map((c) => c.nowServing)).toEqual([2, 7]);
    const same = newCalls(second.seen, [line('a', 2, 't2'), line('b', 7, 't3')]);
    expect(same.calls).toEqual([]);
    const again = newCalls(same.seen, [line('a', 2, 't9')]);
    expect(again.calls.map((c) => c.nowServing)).toEqual([2]);
  });
  it('says the token and where to go, in the display language', () => {
    expect(announcement(line('a', 12, 't'), 'en')).toBe('Token number 12, please go to Room 4.');
    expect(announcement(line('a', 12, 't', ''), 'en')).toBe('Token number 12, please go to Dr. Anjali Deshmukh.');
    expect(announcement(line('a', 12, 't'), 'mr')).toBe('टोकन क्रमांक 12, कृपया Room 4 येथे या.');
    expect(announcement(line('a', 12, 't'), 'hi')).toMatch(/टोकन/);
  });
  it('shows the server clock', () => expect(clockText('2027-01-04T21:05:33')).toBe('21:05'));
});
