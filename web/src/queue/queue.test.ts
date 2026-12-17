import { describe, expect, it, vi } from 'vitest';
import { ApiProblem, sseParser } from '../api/client';
import { queueProblem, subscribeQueue, tokenNumber, tokenTag } from './queue';

describe('server-sent events', () => {
  it('splits events across chunks and ignores comments', () => {
    const got: [string, string][] = [];
    const feed = sseParser((e, d) => got.push([e, d]));
    feed('event:queue\ndata:{"version":3}\n\n:ping\n\nevent: queue\nda');
    feed('ta: {"version":4}\r\n\r\n');
    expect(got).toEqual([['queue', '{"version":3}'], ['queue', '{"version":4}']]);
  });
  it('reconnects after the stream ends and stops for good when told', async () => {
    vi.useFakeTimers();
    const versions: number[] = [];
    let calls = 0;
    const stream = vi.fn(async (_url: string, onEvent: (e: string, d: string) => void) => {
      calls++;
      onEvent('queue', JSON.stringify({ version: calls }));
      onEvent('other', '{}');
    });
    const sub = subscribeQueue('R:1:2027-01-04', (v) => versions.push(v), { retryMs: 1000, stream });
    await vi.advanceTimersByTimeAsync(2500);
    sub.stop();
    await vi.advanceTimersByTimeAsync(5000);
    expect(versions).toEqual([1, 2, 3]);
    expect(stream.mock.calls[0][0]).toBe('/api/queue/events?sessionKey=R%3A1%3A2027-01-04');
    vi.useRealTimers();
  });
  it('does not keep retrying when access is refused', async () => {
    vi.useFakeTimers();
    const stream = vi.fn(async () => { throw new ApiProblem(403, { code: 'forbidden' }); });
    subscribeQueue('k', () => undefined, { retryMs: 10, stream });
    await vi.advanceTimersByTimeAsync(100);
    expect(stream).toHaveBeenCalledTimes(1);
    vi.useRealTimers();
  });
});

describe('queue rules', () => {
  it('tags tokens', () => {
    expect(tokenTag({ kind: 'EMERGENCY', recalled: false }, 'en')).toBe('Emergency');
    expect(tokenTag({ kind: 'BOOKED', recalled: false, slotStart: '2027-01-04T10:30:00' }, 'en')).toBe('Booked 10:30');
    expect(tokenTag({ kind: 'WALK_IN', recalled: true }, 'en')).toBe('Walk-in · Missed turn, put back');
  });
  it('reads token numbers', () => {
    expect(tokenNumber(' 12 ')).toBe(12);
    for (const bad of ['', '0', '10000', '1.5', 'x']) expect(tokenNumber(bad)).toBeNull();
  });
  it('explains server refusals in the chosen language', () => {
    expect(queueProblem(new ApiProblem(422, { code: 'queue-changed' }), 'en')).toMatch(/changed on another screen/);
    expect(queueProblem(new ApiProblem(403, {}), 'en')).toBe('You are not allowed to do this.');
    expect(queueProblem(new ApiProblem(422, { code: 'token-number-used' }), 'mr')).not.toMatch(/[a-z]{4}/);
    expect(queueProblem(new Error('x'), 'en')).toMatch(/did not work/);
  });
});

describe('India time', () => {
  it('is 5:30 ahead of UTC, past midnight too', async () => {
    const { istNow } = await import('./queue');
    expect(istNow(new Date('2027-01-04T19:00:00Z'))).toBe('2027-01-05T00:30');
  });
});
