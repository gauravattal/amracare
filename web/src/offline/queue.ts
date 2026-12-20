// DEV-043 (handbook 9aa): the offline counter's work queue and what it keeps for working offline.
// Every action is a command with its own id and the device's next sequence number (EC-56), kept encrypted until the
// server has applied it. Sending is safe to repeat (EC-60): the server answers a command it already has with the
// same result. Reference data (charges, today's sessions, patients seen) is kept for 72 hours at most (EC-58).
import type { OfflineStore } from './store';
import { documentNumber, expired, financialYear } from './offline';

export type CommandType = 'PATIENT_REGISTER' | 'PATIENT_UPDATE' | 'QUEUE_CHECKIN' | 'BILL_CASH';
const PART: Record<CommandType, 'patient' | 'change' | 'checkin' | 'bill'> = {
  PATIENT_REGISTER: 'patient', PATIENT_UPDATE: 'change', QUEUE_CHECKIN: 'checkin', BILL_CASH: 'bill',
};

export interface Command {
  commandId: string; seq: number; type: CommandType; doneAt: string; doneByName: string;
  patient?: unknown; change?: unknown; checkin?: unknown; bill?: unknown;
  label: string;   // for the screen only; not sent
}
export interface Result {
  commandId: string; seq: number; status: 'APPLIED' | 'REJECTED' | 'WAITING' | 'STOPPED'; errorCode?: string; error?: string;
  patientNumber?: string; tokenNumber?: number; billNumber?: string; receiptNumber?: string; conflicts?: number;
}
export interface Outcome { label: string; result: Result; at: number }
export interface Series { code: string; fy: string; lastBill: number; lastReceipt: number }
export interface Kept<T> { savedAt: number; value: T }

export type Send = (commands: Omit<Command, 'label'>[]) => Promise<{ results: Result[]; lastSeq: number }>;

export class OfflineQueue {
  constructor(private store: OfflineStore, private now: () => number = Date.now) {}

  async add(type: CommandType, body: unknown, doneByName: string, label: string): Promise<Command> {
    const seq = ((await this.store.get<number>('kv', 'seq')) ?? 0) + 1;
    const c: Command = { commandId: crypto.randomUUID(), seq, type, doneAt: new Date(this.now()).toISOString(), doneByName, [PART[type]]: body, label };
    await this.store.put('commands', seq, c);
    await this.store.put('kv', 'seq', seq);
    return c;
  }

  async waiting(): Promise<Command[]> { return (await this.store.all<Command>('commands')).sort((a, b) => a.seq - b.seq); }

  /** Sends what is waiting, in order. Applied and rejected commands leave the queue; their outcome is kept for the screen. */
  async sync(send: Send): Promise<{ applied: number; rejected: Outcome[]; stopped?: Result }> {
    const cmds = await this.waiting();
    if (cmds.length === 0) return { applied: 0, rejected: [] };
    const res = await send(cmds.map(({ label: _l, ...c }) => c));
    let applied = 0;
    const rejected: Outcome[] = [];
    let stopped: Result | undefined;
    const outcomes = (await this.store.get<Outcome[]>('kv', 'outcomes')) ?? [];
    for (const r of res.results) {
      const c = cmds.find((x) => x.commandId === r.commandId);
      if (!c) continue;
      if (r.status === 'APPLIED' || r.status === 'REJECTED') {
        await this.store.delete('commands', c.seq);
        const o = { label: c.label, result: r, at: this.now() };
        outcomes.unshift(o);
        if (r.status === 'APPLIED') applied++; else rejected.push(o);
      } else stopped = r;
    }
    await this.store.put('kv', 'outcomes', outcomes.slice(0, 50));
    return { applied, rejected, stopped };
  }

  async outcomes(): Promise<Outcome[]> { return (await this.store.get<Outcome[]>('kv', 'outcomes')) ?? []; }

  // ---------------------------------------------------------------- the device's own numbers

  async setSeries(code: string, fy: string, serverBill: number, serverReceipt: number): Promise<Series> {
    const s = await this.store.get<Series>('kv', 'series');
    const same = s && s.code === code && s.fy === fy;
    const next: Series = { code, fy, lastBill: Math.max(same ? s.lastBill : 0, serverBill), lastReceipt: Math.max(same ? s.lastReceipt : 0, serverReceipt) };
    await this.store.put('kv', 'series', next);
    return next;
  }

  /** Takes the device's next bill and receipt numbers (a new financial year starts again at 1). */
  async takeNumbers(withReceipt: boolean): Promise<{ bill: string; receipt: string | null }> {
    const s = await this.store.get<Series>('kv', 'series');
    if (!s) throw new Error('series-unknown');
    const fy = financialYear(new Date(this.now()));
    const cur = s.fy === fy ? s : { ...s, fy, lastBill: 0, lastReceipt: 0 };
    const next = { ...cur, lastBill: cur.lastBill + 1, lastReceipt: cur.lastReceipt + (withReceipt ? 1 : 0) };
    await this.store.put('kv', 'series', next);
    return { bill: documentNumber(`B${s.code}`, fy, next.lastBill), receipt: withReceipt ? documentNumber(`R${s.code}`, fy, next.lastReceipt) : null };
  }

  async series(): Promise<Series | undefined> { return this.store.get<Series>('kv', 'series'); }

  // ---------------------------------------------------------------- kept reference data (72 hours at most)

  async keep<T>(name: string, value: T): Promise<void> { await this.store.put('kv', `ref:${name}`, { savedAt: this.now(), value } satisfies Kept<T>); }

  async kept<T>(name: string): Promise<T | undefined> {
    const k = await this.store.get<Kept<T>>('kv', `ref:${name}`);
    if (!k) return undefined;
    if (expired(k.savedAt, this.now())) { await this.store.delete('kv', `ref:${name}`); return undefined; }
    return k.value;
  }
}
