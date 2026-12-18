// A pretend triage and vitals API for the DEV-029 browser tests (with fake-schedules.ts for the sessions). The real
// ranges are tested in the backend (VitalRangesTest, VitalsIT).
import type { Page, Request } from '@playwright/test';

export interface FakeClinical { requests: Request[] }

const flag = (measure: string, value: string, level: string, usual: string) => ({ measure, value, level, usual });

export async function fakeClinical(page: Page): Promise<FakeClinical> {
  const reg: FakeClinical = { requests: [] };
  let version = 3;
  const readings: Record<string, Record<string, unknown>> = {
    'tok-2': { id: 'v-2', patientId: 'p-2', tokenId: 'tok-2', facilityId: 'f', recordedAt: '2027-01-04T04:40:00Z', recordedBy: 'nisha',
      spo2: 86, pulse: 124, ageEstimated: false, worstLevel: 'CRITICAL_LOW',
      assessment: [flag('PULSE', '124 /min', 'HIGH', '60–100 /min'), flag('SPO2', '86 %', 'CRITICAL_LOW', '94–100 %')] },
  };
  const lines = () => {
    const base = [
      { tokenId: 'tok-1', number: 1, kind: 'WALK_IN', status: 'CALLED', patientId: 'p-1', patientName: 'Prakash Gulhane',
        patientNumber: 'SSH1/2627/000011', sex: 'MALE', ageYears: 58, ageMonths: 700, ageEstimated: false, allergies: ['Penicillin'] },
      { tokenId: 'tok-2', number: 2, kind: 'WALK_IN', status: 'WAITING', ahead: 0, patientId: 'p-2', patientName: 'Vandana Gulhane',
        patientNumber: 'SSH1/2627/000012', sex: 'FEMALE', ageYears: 54, ageMonths: 650, ageEstimated: true, allergies: [] },
      { tokenId: 'tok-3', number: 3, kind: 'BOOKED', status: 'WAITING', ahead: 1, patientId: 'p-3', patientName: 'Aarav Gulhane',
        patientNumber: 'SSH1/2627/000013', sex: 'MALE', ageYears: 0, ageMonths: 8, ageEstimated: false, allergies: [] },
    ];
    return base.map((l) => ({ ...l, latest: readings[l.tokenId] }));
  };
  const session = (key: string) => {
    const date = key.split(':').at(-1)!;
    return { key, date, doctorId: 'd-1', doctorName: 'Dr. Anjali Deshmukh', specialty: 'General Medicine', facilityId: 'f', facilityName: 'Main hospital',
      start: `${date}T10:00:00`, end: `${date}T13:00:00`, slotMinutes: 10, room: 'OPD 1', status: 'OPEN', changed: false, extra: false, slots: [] };
  };
  await page.route(/\/api\/(triage|vitals|patients\/[^/]+\/vitals|queue\/(next|events))/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    if (url.pathname === '/api/queue/events') return route.fulfill({ status: 200, contentType: 'text/event-stream', body: `event: queue\ndata: {"version":${version}}\n\n` });
    if (url.pathname === '/api/triage') return route.fulfill({ json: { session: session(url.searchParams.get('sessionKey')!), queueVersion: version, lines: lines() } });
    if (url.pathname === '/api/queue/next') { version++; return route.fulfill({ json: {} }); }
    if (/\/api\/patients\/[^/]+\/vitals/.test(url.pathname)) return route.fulfill({ json: [
      { id: 'v-old', patientId: 'p-1', facilityId: 'f', recordedAt: '2026-11-02T05:00:00Z', recordedBy: 'nisha', systolic: 150, diastolic: 96,
        ageEstimated: false, worstLevel: 'HIGH', assessment: [flag('SYSTOLIC', '150 mmHg', 'HIGH', '90–139 mmHg'), flag('DIASTOLIC', '96 mmHg', 'HIGH', '50–89 mmHg')] },
    ] });
    if (url.pathname === '/api/vitals') {
      const b = req.postDataJSON();
      const assessment = [];
      if (b.temperatureC != null) assessment.push(flag('TEMPERATURE', `${b.temperatureC.toFixed(1)} °C`, b.temperatureC >= 38 ? 'HIGH' : 'NORMAL', '36.0–37.9 °C'));
      if (b.systolic != null) assessment.push(flag('SYSTOLIC', `${b.systolic} mmHg`, b.systolic >= 140 ? 'HIGH' : 'NORMAL', '90–139 mmHg'));
      if (b.diastolic != null) assessment.push(flag('DIASTOLIC', `${b.diastolic} mmHg`, b.diastolic >= 90 ? 'HIGH' : 'NORMAL', '50–89 mmHg'));
      const r = { id: `v-${Date.now()}`, ...b, facilityId: 'f', recordedAt: new Date().toISOString(), recordedBy: 'nisha', ageEstimated: false,
        worstLevel: assessment.some((a) => a.level !== 'NORMAL') ? 'HIGH' : 'NORMAL', assessment };
      readings[b.tokenId] = r;
      return route.fulfill({ status: 201, json: r });
    }
    const voided = url.pathname.match(/^\/api\/vitals\/([^/]+)\/void$/);
    if (voided) {
      const k = Object.keys(readings).find((t) => readings[t].id === voided[1])!;
      const r = { ...readings[k], voidedAt: new Date().toISOString(), voidReason: req.postDataJSON().reason };
      delete readings[k];
      return route.fulfill({ json: r });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  return reg;
}
