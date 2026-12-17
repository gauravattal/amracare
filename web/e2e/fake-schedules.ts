// A pretend schedule API for the DEV-025 browser tests: two doctors, the day's sessions (one on leave, one night clinic
// past midnight), a weekly timetable and leave. It answers like the server for what the screen asks; the real rules
// are tested in the backend (SessionCalendarTest, SchedulesIT) and end to end in qa/e2e.
import type { Page, Request } from '@playwright/test';
import { BRANCH_MAIN } from './fake-keycloak';

export interface FakeSchedules { requests: Request[]; cancelled: Set<string> }

const slots = (date: string, from: string, count: number, minutes: number, nextDayAfter?: number) => {
  const out: string[] = [];
  let [h, m] = from.split(':').map(Number);
  let d = date;
  for (let i = 0; i < count; i++) {
    out.push(`${d}T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`);
    m += minutes; if (m >= 60) { h += Math.floor(m / 60); m %= 60; }
    if (h >= 24) { h -= 24; d = nextDayAfter ? nextDay(date) : d; }
  }
  return out;
};
const nextDay = (date: string) => new Date(Date.parse(`${date}T00:00:00Z`) + 86400000).toISOString().slice(0, 10);

const DOCTORS = [
  { id: 'd-1', fullName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine', qualification: 'MBBS, MD', registrationNumber: 'MMC-1',
    slotMinutes: 10, active: true, hasLogin: false, version: 0 },
  { id: 'd-2', fullName: 'Dr. Sneha Kale', specialty: 'Obstetrics and Gynaecology', slotMinutes: 15, active: true, hasLogin: false, version: 0 },
  { id: 'd-3', fullName: 'Dr. Imran Shaikh', specialty: 'General Medicine (night clinic)', slotMinutes: 10, active: true, hasLogin: false, version: 0 },
];

export async function fakeSchedules(page: Page): Promise<FakeSchedules> {
  const reg: FakeSchedules = { requests: [], cancelled: new Set() };
  const doctors = [...DOCTORS];
  const rules = [
    { id: 'r-1', doctorId: 'd-1', facilityId: BRANCH_MAIN.id, facilityName: BRANCH_MAIN.name, weekday: 1, start: '10:00:00', end: '13:00:00',
      pastMidnight: false, slotMinutes: 10, room: 'OPD 1', validFrom: '2026-01-01', current: true },
  ];
  const exceptions: Record<string, unknown>[] = [];
  const sessionsFor = (date: string) => [
    { key: `R:r-1:${date}`, date, doctorId: 'd-1', doctorName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine',
      facilityId: BRANCH_MAIN.id, facilityName: BRANCH_MAIN.name, start: `${date}T10:00:00`, end: `${date}T13:00:00`, slotMinutes: 10,
      room: 'OPD 1', ruleId: 'r-1', exceptionId: reg.cancelled.has(date) ? 'x-c' : undefined,
      status: reg.cancelled.has(date) ? 'CANCELLED' : 'OPEN', changed: false, extra: false,
      reason: reg.cancelled.has(date) ? 'Doctor in surgery' : undefined,
      slots: reg.cancelled.has(date) ? [] : slots(date, '10:00', 18, 10) },
    { key: `R:r-2:${date}`, date, doctorId: 'd-2', doctorName: 'Dr. Sneha Kale', specialty: 'Obstetrics and Gynaecology',
      facilityId: BRANCH_MAIN.id, facilityName: BRANCH_MAIN.name, start: `${date}T16:00:00`, end: `${date}T19:00:00`, slotMinutes: 15,
      room: 'OPD 3', ruleId: 'r-2', exceptionId: 'x-l', status: 'ON_LEAVE', changed: false, extra: false,
      reason: 'Medical conference', slots: [] },
    { key: `R:r-3:${date}`, date, doctorId: 'd-3', doctorName: 'Dr. Imran Shaikh', specialty: 'General Medicine (night clinic)',
      facilityId: BRANCH_MAIN.id, facilityName: BRANCH_MAIN.name, start: `${date}T21:00:00`, end: `${nextDay(date)}T01:00:00`,
      slotMinutes: 10, room: 'Casualty OPD', ruleId: 'r-3', status: 'OPEN', changed: false, extra: false,
      slots: slots(date, '21:00', 24, 10, 1) },
  ];

  await page.route(/\/api\/(doctors|sessions|schedule-rules|schedule-exceptions)(\/|\?|$)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    const body = req.postData() ? JSON.parse(req.postData()!) : {};
    if (path === '/api/sessions' && req.method() === 'GET') {
      return route.fulfill({ json: sessionsFor(url.searchParams.get('from') ?? new Date().toISOString().slice(0, 10)) });
    }
    if (path === '/api/sessions/cancel') { reg.cancelled.add(body.date); return route.fulfill({ status: 201, json: { id: 'x-c', kind: 'CANCEL', ...body } }); }
    if (path === '/api/doctors' && req.method() === 'GET') return route.fulfill({ json: doctors });
    if (path === '/api/doctors' && req.method() === 'POST') {
      const d = { id: `d-${doctors.length + 1}`, active: true, hasLogin: false, version: 0, slotMinutes: 10, ...body };
      doctors.push(d);
      return route.fulfill({ status: 201, json: d });
    }
    let m = path.match(/^\/api\/doctors\/([^/]+)\/rules$/);
    if (m) return route.fulfill({ json: rules.filter((r) => r.doctorId === m![1]) });
    m = path.match(/^\/api\/doctors\/([^/]+)\/exceptions$/);
    if (m) return route.fulfill({ json: exceptions.filter((e) => e.doctorId === m![1]) });
    m = path.match(/^\/api\/doctors\/([^/]+)\/leave$/);
    if (m) {
      const e = { id: `x-${exceptions.length + 1}`, doctorId: m[1], kind: 'LEAVE', createdAt: new Date().toISOString(), sessionsAffected: 2, ...body };
      exceptions.push(e);
      return route.fulfill({ status: 201, json: e });
    }
    if (path === '/api/schedule-rules' && req.method() === 'POST') {
      const r = { id: `r-${rules.length + 10}`, facilityName: BRANCH_MAIN.name, pastMidnight: body.end <= body.start, current: true,
        slotMinutes: 10, validFrom: body.validFrom, ...body };
      rules.push(r);
      return route.fulfill({ status: 201, json: r });
    }
    return route.fulfill({ status: 404, contentType: 'application/problem+json', json: { status: 404, code: 'not-faked', title: 'x' } });
  });
  return reg;
}
