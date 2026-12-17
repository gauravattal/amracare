// A pretend OPD queue API for the DEV-027 browser tests. Works with fake-schedules.ts (sessions) and fake-patients.ts
// (patient search). Keeps one queue per session key; the real rules are tested in the backend (QueueIT) and end to
// end in qa/e2e. The event stream answers with the current version and ends, so the screen reconnects every few
// seconds: bump() changes the queue "from another desk" to test live updates.
import type { Page, Request } from '@playwright/test';

type Tok = { id: string; number: number; patientId: string; patientName: string; patientNumber: string; kind: string; status: string;
  recalled: boolean; issuedAt: string; version: number; cancelReason?: string; finishedAt?: string };

export interface FakeQueue { requests: Request[]; bump: (key: string) => void }

const NAMES: Record<string, [string, string]> = {
  'p-1': ['Prakash Gulhane', 'SSH1/2627/000011'], 'p-2': ['Vandana Gulhane', 'SSH1/2627/000012'],
  'p-3': ['Aarav Gulhane', 'SSH1/2627/000013'], 'p-4': ['Sunanda Wankhede', 'SSH1/2627/000014'],
};

export async function fakeQueue(page: Page): Promise<FakeQueue> {
  const queues = new Map<string, { tokens: Tok[]; next: number; version: number; late?: number }>();
  const q = (key: string) => {
    if (!queues.has(key)) {
      const s = { tokens: [] as Tok[], next: 1, version: 1 };
      queues.set(key, s);
      for (const p of ['p-2', 'p-4']) add(s, p, 'WALK_IN');
    }
    return queues.get(key)!;
  };
  let n = 0;
  function add(s: { tokens: Tok[]; next: number }, patientId: string, kind: string): Tok {
    const tok: Tok = { id: `t-${++n}`, number: s.next++, patientId, patientName: NAMES[patientId]?.[0] ?? patientId,
      patientNumber: NAMES[patientId]?.[1] ?? 'N', kind, status: 'WAITING', recalled: false, issuedAt: new Date().toISOString(), version: 0 };
    if (kind === 'EMERGENCY') {
      const at = s.tokens.findIndex((t) => t.status === 'WAITING' && t.kind !== 'EMERGENCY');
      s.tokens.splice(at < 0 ? s.tokens.length : at, 0, tok);
    } else s.tokens.push(tok);
    return tok;
  }
  const reg: FakeQueue = { requests: [], bump: (key) => {
    const s = q(key);
    const cur = s.tokens.find((t) => t.status === 'CALLED');
    if (cur) cur.status = 'DONE';
    const w = s.tokens.find((t) => t.status === 'WAITING');
    if (w) w.status = 'CALLED';
    s.version++;
  } };
  const session = (key: string) => {
    const date = key.split(':').at(-1)!;
    return { key, date, doctorId: 'd-1', doctorName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine', facilityId: '0193b7a0-0000-7000-8000-0000000000f1',
      facilityName: 'Main hospital', start: `${date}T10:00:00`, end: `${date}T13:00:00`, slotMinutes: 10, room: 'OPD 1', status: 'OPEN',
      changed: false, extra: false, slots: [] };
  };
  const view = (key: string) => {
    const s = q(key);
    const waiting = s.tokens.filter((t) => t.status === 'WAITING').map((t, i) => ({ ...t, ahead: i }));
    return { session: session(key), nowServing: s.tokens.find((t) => t.status === 'CALLED'), waiting,
      skipped: s.tokens.filter((t) => t.status === 'SKIPPED'), finished: s.tokens.filter((t) => ['DONE', 'CANCELLED'].includes(t.status)).reverse(),
      doneCount: s.tokens.filter((t) => t.status === 'DONE').length, nextNumber: s.next, acceptingTokens: true, lateMinutes: s.late, version: s.version };
  };
  const problem = (code: string, detail: string) =>
    ({ status: 422, contentType: 'application/problem+json', json: { status: 422, code, detail, title: 'Cannot do this', requestId: 'r-test' } });

  await page.route(/\/api\/queue(\/|\?|$)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    const body = req.postData() ? JSON.parse(req.postData()!) : {};
    if (path === '/api/queue/events') {
      const key = url.searchParams.get('sessionKey')!;
      return route.fulfill({ status: 200, contentType: 'text/event-stream', body: `event: queue\ndata: {"version":${q(key).version}}\n\n` });
    }
    if (req.method() === 'GET') return route.fulfill({ json: view(url.searchParams.get('sessionKey')!) });
    const tokId = path.match(/^\/api\/queue\/tokens\/([^/]+)\//)?.[1];
    const key = tokId ? [...queues.entries()].find(([, s]) => s.tokens.some((t) => t.id === tokId))![0] : body.sessionKey as string;
    const s = q(key);
    if (body.version != null && body.version !== s.version) return route.fulfill(problem('queue-changed', 'The queue was changed on another screen.'));
    const cur = () => s.tokens.find((t) => t.status === 'CALLED');
    const waitingList = () => s.tokens.filter((t) => t.status === 'WAITING');
    if (path === '/api/queue/tokens') {
      if (s.tokens.some((t) => t.patientId === body.patientId && ['WAITING', 'CALLED'].includes(t.status)))
        return route.fulfill(problem('already-in-queue', 'This patient already has a token in this session.'));
      const tok = add(s, body.patientId, body.emergency ? 'EMERGENCY' : 'WALK_IN');
      s.version++;
      return route.fulfill({ status: 201, json: { ...tok, ahead: waitingList().indexOf(tok) } });
    }
    if (path === '/api/queue/next') {
      const c = cur(); if (c) c.status = 'DONE';
      const w = waitingList()[0]; if (w) w.status = 'CALLED';
    } else if (path === '/api/queue/back') {
      const c = cur();
      const last = s.tokens.filter((t) => t.status === 'DONE').at(-1);
      if (!c && !last) return route.fulfill(problem('nothing-to-undo', 'There is no call to undo.'));
      if (c) { c.status = 'WAITING'; s.tokens.splice(s.tokens.indexOf(c), 1); s.tokens.splice(s.tokens.indexOf(waitingList()[0] ?? s.tokens.at(-1)!), 0, c); }
      if (last) last.status = 'CALLED';
    } else if (path === '/api/queue/jump') {
      const target = s.tokens.find((t) => t.number === body.number);
      if (!target) return route.fulfill(problem('token-not-found', 'No such token.'));
      const c = cur(); if (c) c.status = 'DONE';
      target.status = 'CALLED';
    } else if (path === '/api/queue/restart-numbering') {
      if (s.tokens.some((t) => t.number === body.from)) return route.fulfill(problem('token-number-used', 'Used.'));
      s.next = body.from;
    } else if (path.endsWith('/skip')) {
      const t = s.tokens.find((x) => x.id === tokId)!;
      t.status = 'WAITING'; t.recalled = true;
      s.tokens.splice(s.tokens.indexOf(t), 1);
      const w = waitingList();
      s.tokens.splice(w.length >= 3 ? s.tokens.indexOf(w[2]) + 1 : s.tokens.length, 0, t);
      const nx = waitingList().find((x) => x.id !== t.id); if (nx) nx.status = 'CALLED';
    } else if (path.endsWith('/move')) {
      const t = s.tokens.find((x) => x.id === tokId)!;
      const w = waitingList(); const i = w.indexOf(t); const other = w[body.direction === 'UP' ? i - 1 : i + 1];
      const a = s.tokens.indexOf(t), b = s.tokens.indexOf(other); s.tokens[a] = other; s.tokens[b] = t;
    } else if (path.endsWith('/cancel')) {
      const t = s.tokens.find((x) => x.id === tokId)!; t.status = 'CANCELLED'; t.cancelReason = body.reason;
    } else if (path === '/api/queue/late') {
      s.late = body.minutes; s.version++;
      return route.fulfill({ json: { queue: view(key), patientsTold: waitingList().length } });
    } else return route.fulfill(problem('not-in-fake', path));
    s.version++;
    return route.fulfill({ json: view(key) });
  });
  return reg;
}
