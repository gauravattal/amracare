// A pretend appointments API for the DEV-026 browser tests (session book, booking, arrival, delete, waitlist). Works
// with fake-schedules.ts (sessions) and fake-patients.ts (patient search). The real rules are tested in the backend
// (AppointmentsIT) and end to end in qa/e2e.
import type { Page, Request } from '@playwright/test';

export interface FakeAppointments { requests: Request[] }

type Appt = Record<string, unknown> & { id: string; slotStart: string; status: string; patientId: string };
type Wait = Record<string, unknown> & { id: string; status: string; patientId: string };

const NAMES: Record<string, [string, string]> = {
  'p-1': ['Prakash Gulhane', 'SSH1/2627/000011'], 'p-2': ['Vandana Gulhane', 'SSH1/2627/000012'],
  'p-3': ['Aarav Gulhane', 'SSH1/2627/000013'], 'p-4': ['Sunanda Wankhede', 'SSH1/2627/000014'],
};

export async function fakeAppointments(page: Page, opts: { full?: boolean } = {}): Promise<FakeAppointments> {
  const reg: FakeAppointments = { requests: [] };
  let appts: Appt[] = [];
  let waits: Wait[] = [];
  let n = 0;
  let seeded = '';
  const slotsOf = (date: string) => Array.from({ length: 18 }, (_, i) => {
    const m = 10 * 60 + i * 10;
    return `${date}T${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}:00`;
  });
  const appt = (patientId: string, slotStart: string, extra: Record<string, unknown> = {}): Appt => ({
    id: `a-${++n}`, sessionKey: 'k', sessionDate: slotStart.slice(0, 10), slotStart, slotMinutes: 10, doctorId: 'd-1',
    doctorName: 'Dr. Anjali Deshmukh', facilityId: 'f', patientId, patientName: NAMES[patientId]?.[0] ?? `Patient ${patientId}`,
    patientNumber: NAMES[patientId]?.[1] ?? `N-${patientId}`, source: 'DESK', status: 'BOOKED', bookedAt: new Date().toISOString(),
    version: 0, ...extra });
  const seed = (date: string) => {
    if (seeded === date) return;
    seeded = date;
    const slots = slotsOf(date);
    appts = [appt('p-2', slots[0])];
    waits = [];
    if (opts.full) {
      appts = slots.filter((_, i) => i !== 1).map((s, i) => appt(i === 0 ? 'p-2' : `x-${i}`, s));
      waits = [
        { id: 'w-1', sessionKey: 'k', patientId: 'p-4', patientName: 'Sunanda Wankhede', patientNumber: 'SSH1/2627/000014', status: 'OFFERED',
          position: 1, createdAt: new Date().toISOString(), offerSlotStart: slots[1], offerExpiresAt: '2027-01-04T04:40:00Z' },
        { id: 'w-2', sessionKey: 'k', patientId: 'p-1', patientName: 'Prakash Gulhane', patientNumber: 'SSH1/2627/000011', status: 'WAITING',
          position: 2, createdAt: new Date().toISOString() },
      ];
    }
  };

  await page.route(/\/api\/(session-book|appointments|waitlist)(\/|\?|$)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    const body = req.postData() ? JSON.parse(req.postData()!) : {};
    if (path === '/api/session-book') {
      const key = url.searchParams.get('key')!;
      const date = key.split(':').at(-1)!;
      seed(date);
      const live = appts.filter((a) => a.status !== 'CANCELLED');
      const held = new Map(waits.filter((w) => w.status === 'OFFERED').map((w) => [w.offerSlotStart as string, w.id]));
      const slots = slotsOf(date).map((s) => {
        const a = live.find((x) => x.slotStart === s);
        return { start: s, state: a ? 'BOOKED' : held.has(s) ? 'HELD' : 'FREE', appointmentId: a?.id, heldBy: held.get(s) };
      });
      const free = slots.filter((s) => s.state === 'FREE').length;
      return route.fulfill({ json: {
        session: { key, date, doctorId: 'd-1', doctorName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine', facilityId: 'f',
          facilityName: 'Main hospital', start: `${date}T10:00:00`, end: `${date}T13:00:00`, slotMinutes: 10, room: 'OPD 1', status: 'OPEN',
          changed: false, extra: false, slots: slotsOf(date) },
        slots, appointments: url.searchParams.get('includeCancelled') === 'true' ? appts : live, waitlist: waits,
        booked: live.length, free, full: free === 0, graceMinutes: 15, offerMinutes: 10 } });
    }
    if (path === '/api/appointments' && req.method() === 'POST') {
      const a = appt(body.patientId, body.slotStart, { source: body.source ?? 'DESK', note: body.note });
      appts.push(a);
      return route.fulfill({ status: 201, json: a });
    }
    let m = path.match(/^\/api\/appointments\/([^/]+)\/(check-in|cancel)$/);
    if (m) {
      const a = appts.find((x) => x.id === m![1])!;
      if (m[2] === 'check-in') Object.assign(a, { status: 'ARRIVED', arrivedAt: new Date().toISOString(), arrivedOnTime: true, joinsAs: 'BOOKED' });
      else Object.assign(a, { status: 'CANCELLED', cancelledAt: new Date().toISOString(), cancelReason: body.reason });
      return route.fulfill({ json: a });
    }
    if (path === '/api/waitlist' && req.method() === 'POST') {
      const w: Wait = { id: `w-${++n}`, sessionKey: body.sessionKey, patientId: body.patientId, patientName: NAMES[body.patientId]?.[0] ?? body.patientId,
        patientNumber: NAMES[body.patientId]?.[1] ?? '', status: 'WAITING', position: waits.filter((x) => x.status === 'WAITING' || x.status === 'OFFERED').length + 1,
        createdAt: new Date().toISOString() };
      waits.push(w);
      return route.fulfill({ status: 201, json: w });
    }
    m = path.match(/^\/api\/waitlist\/([^/]+)\/(accept|decline|remove)$/);
    if (m) {
      const w = waits.find((x) => x.id === m![1])!;
      if (m[2] === 'accept') { appts.push(appt(w.patientId, w.offerSlotStart as string, { source: 'WAITLIST' })); w.status = 'BOOKED'; }
      if (m[2] === 'decline') w.status = 'DECLINED';
      if (m[2] === 'remove') Object.assign(w, { status: 'REMOVED', resolveReason: body.reason });
      w.position = undefined;
      return route.fulfill({ json: w });
    }
    return route.fulfill({ status: 404, contentType: 'application/problem+json', json: { status: 404, code: 'not-faked', title: 'x' } });
  });
  return reg;
}
