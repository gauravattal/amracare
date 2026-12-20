import 'fake-indexeddb/auto';
import { afterEach, describe, expect, it } from 'vitest';
import { KEEP_MS } from './offline';
import { OfflineQueue, type Result } from './queue';
import { DB_NAME, OfflineStore } from './store';

let store: OfflineStore | null = null;
afterEach(async () => { store?.close(); store = null; await new Promise((ok) => { const r = indexedDB.deleteDatabase(DB_NAME); r.onsuccess = r.onerror = () => ok(null); }); });

describe('the offline queue (DEV-043)', () => {
  it('keeps every value encrypted', async () => {
    store = await OfflineStore.open();
    await store.put('kv', 'x', { name: 'Asha Patil' });
    expect(await store.get('kv', 'x')).toEqual({ name: 'Asha Patil' });
    expect(JSON.stringify(await store.raw('kv', 'x'))).not.toContain('Asha');
  });

  it('numbers commands in order and sends them again until applied (EC-56, EC-60)', async () => {
    store = await OfflineStore.open();
    const q = new OfflineQueue(store);
    const a = await q.add('PATIENT_REGISTER', { patientId: 'p1' }, 'Rita', 'Register Asha');
    const b = await q.add('QUEUE_CHECKIN', { patientId: 'p1' }, 'Rita', 'Token for Asha');
    expect([a.seq, b.seq]).toEqual([1, 2]);
    const sent: unknown[][] = [];
    // the first try: the network drops before the answer
    await expect(q.sync(async (c) => { sent.push(c); throw new TypeError('Failed to fetch'); })).rejects.toThrow();
    expect((await q.waiting()).length).toBe(2);
    // the second try: same ids, both applied
    const r = await q.sync(async (c) => {
      sent.push(c);
      return { results: c.map((x) => ({ commandId: x.commandId, seq: x.seq, status: 'APPLIED' }) as Result), lastSeq: 2 };
    });
    expect(r.applied).toBe(2);
    expect(sent[0]).toEqual(sent[1]);
    expect((sent[1] as { label?: string }[])[0].label).toBeUndefined();
    expect(await q.waiting()).toEqual([]);
    expect((await q.outcomes()).map((o) => o.label)).toEqual(['Token for Asha', 'Register Asha']);
  });

  it('keeps going past a rejected command and stops at one it may not send', async () => {
    store = await OfflineStore.open();
    const q = new OfflineQueue(store);
    for (const l of ['one', 'two', 'three']) await q.add('PATIENT_UPDATE', {}, 'Rita', l);
    const r = await q.sync(async (c) => ({ results: [
      { commandId: c[0].commandId, seq: 1, status: 'REJECTED', errorCode: 'patient-not-found', error: 'x' },
      { commandId: c[1].commandId, seq: 2, status: 'STOPPED', errorCode: 'forbidden' },
    ] as Result[], lastSeq: 1 }));
    expect(r.rejected.map((o) => o.label)).toEqual(['one']);
    expect(r.stopped?.errorCode).toBe('forbidden');
    expect((await q.waiting()).map((c) => c.label)).toEqual(['two', 'three']);
  });

  it("takes the device's own bill and receipt numbers, never behind the server's", async () => {
    let now = Date.parse('2027-03-31T10:00:00Z');
    store = await OfflineStore.open();
    const q = new OfflineQueue(store, () => now);
    await q.setSeries('07', '2627', 4, 2);
    expect(await q.takeNumbers(true)).toEqual({ bill: 'B07/2627/000005', receipt: 'R07/2627/000003' });
    expect(await q.takeNumbers(false)).toEqual({ bill: 'B07/2627/000006', receipt: null });
    await q.setSeries('07', '2627', 3, 1);   // the server is behind while bills wait to sync: keep ours
    expect((await q.series())?.lastBill).toBe(6);
    now = Date.parse('2027-04-01T10:00:00Z');   // a new financial year starts again
    expect((await q.takeNumbers(true)).bill).toBe('B07/2728/000001');
  });

  it('forgets reference data after 72 hours (EC-58)', async () => {
    let now = 1_000_000;
    store = await OfflineStore.open();
    const q = new OfflineQueue(store, () => now);
    await q.keep('charges', [{ code: 'OPD' }]);
    expect(await q.kept('charges')).toEqual([{ code: 'OPD' }]);
    now += KEEP_MS + 1;
    expect(await q.kept('charges')).toBeUndefined();
  });
});
