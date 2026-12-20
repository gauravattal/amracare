import { describe, expect, it } from 'vitest';
import { KEY, loadCredential, normalCode, wipeLocalData } from './device';

const store = (v: string | null) => ({ getItem: (k: string) => (k === KEY ? v : null) });

describe('the device credential and the wipe (DEV-046)', () => {
  it('reads only a well-formed credential', () => {
    const good = '01a29381-4d61-7673-8e65-b8cc22909f74.' + 'A'.repeat(43);
    expect(loadCredential(store(good))).toBe(good);
    expect(loadCredential(store('garbage'))).toBeNull();
    expect(loadCredential(store(null))).toBeNull();
  });
  it('accepts a code however it is typed', () => {
    expect(normalCode('abcd-efgh')).toBe('ABCDEFGH');
    expect(normalCode(' ABCD EFGH ')).toBe('ABCDEFGH');
    expect(normalCode('ABC')).toBeNull();
  });
  it('wipes storage, databases and caches', async () => {
    const cleared: string[] = [];
    const deleted: string[] = [];
    const r = await wipeLocalData({
      local: { clear: () => cleared.push('local') }, session: { clear: () => cleared.push('session') },
      idb: { databases: async () => [{ name: 'amracare-offline' }, {}], deleteDatabase: (n) => deleted.push(`db:${n}`) },
      caches: { keys: async () => ['app-shell', 'api'], delete: async (k) => { deleted.push(`cache:${k}`); return true; } },
    });
    expect(r).toEqual({ databases: 1, caches: 2 });
    expect(deleted).toEqual(['db:amracare-offline', 'cache:app-shell', 'cache:api']);
    expect(cleared).toEqual(['local', 'session']);
  });
});
