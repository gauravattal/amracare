// A pretend encounters and notes API for the DEV-030 browser tests. The real rules (EC-21, immutability) are tested in
// the backend (EncountersIT); this keeps just enough of them for the screens: versions, reasons, base version.
import type { Page, Request } from '@playwright/test';

export interface FakeNotes { requests: Request[] }
type Version = { version: number; status: 'DRAFT' | 'SIGNED'; text: Record<string, string>; writtenAt: string; writtenBy: string; writtenByName: string; reason?: string };
type Enc = { id: string; patientId: string; patientName: string; patientNumber: string; tokenId?: string; facilityId: string;
  doctorName: string; careStartedAt: string; startedBy: string; versions: Version[] };

const HOUR = 3_600_000;

export async function fakeNotes(page: Page): Promise<FakeNotes> {
  const reg: FakeNotes = { requests: [] };
  const encs: Enc[] = [
    { id: 'e-past', patientId: 'p-1', patientName: 'Prakash Gulhane', patientNumber: 'SSH1/2627/000011', facilityId: 'f', doctorName: 'Dr. Anjali Deshmukh',
      careStartedAt: '2026-11-02T05:00:00Z', startedBy: 'anjali', versions: [
        { version: 1, status: 'SIGNED', text: { chiefComplaint: 'Headache', diagnosis: 'Hypertension', plan: 'Amlodipine 5 mg' },
          writtenAt: '2026-11-02T05:20:00Z', writtenBy: 'anjali', writtenByName: 'Dr. Anjali Deshmukh' }] },
    { id: 'e-late', patientId: 'p-9', patientName: 'Sunil Wankhade', patientNumber: 'SSH1/2627/000019', facilityId: 'f', doctorName: 'Dr. Anjali Deshmukh',
      careStartedAt: new Date(Date.now() - 26 * HOUR).toISOString(), startedBy: 'anjali', versions: [
        { version: 1, status: 'DRAFT', text: { chiefComplaint: 'Cough' }, writtenAt: new Date(Date.now() - 25 * HOUR).toISOString(),
          writtenBy: 'anjali', writtenByName: 'Dr. Anjali Deshmukh' }] },
  ];
  const signedCount = (e: Enc) => e.versions.filter((v) => v.status === 'SIGNED').length;
  const state = (e: Enc) => e.versions.length === 0 ? 'EMPTY' : signedCount(e) === 0 ? 'DRAFT' : signedCount(e) > 1 ? 'AMENDED' : 'SIGNED';
  const full = (e: Enc) => {
    const versions = [...e.versions].reverse();
    const signed = versions.find((v) => v.status === 'SIGNED');
    return { ...e, versions, current: versions[0], signed, state: state(e),
      reasonNeeded: !!signed || Date.now() - Date.parse(e.careStartedAt) > 24 * HOUR };
  };
  const summary = (e: Enc) => {
    const f = full(e);
    return { id: e.id, patientId: e.patientId, patientName: e.patientName, patientNumber: e.patientNumber, doctorName: e.doctorName,
      careStartedAt: e.careStartedAt, state: f.state, diagnosis: (f.signed ?? f.current)?.text.diagnosis, signedAt: f.signed?.writtenAt,
      signedByName: f.signed?.writtenByName, startedBy: e.startedBy };
  };
  const problem = (code: string) => ({ status: 422, json: { status: 422, code, detail: code } });

  await page.route(/\/api\/(encounters|patients\/[^/]+\/encounters)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const path = new URL(req.url()).pathname;
    if (path === '/api/encounters/unsigned') return route.fulfill({ json: encs.filter((e) => signedCount(e) === 0).map(summary) });
    const byPatient = path.match(/^\/api\/patients\/([^/]+)\/encounters$/);
    if (byPatient) return route.fulfill({ json: encs.filter((e) => e.patientId === byPatient[1]).sort((a, b) => b.careStartedAt.localeCompare(a.careStartedAt)).map(summary) });
    const byToken = path.match(/^\/api\/encounters\/by-token\/([^/]+)$/);
    if (byToken) {
      const e = encs.find((x) => x.tokenId === byToken[1]);
      return e ? route.fulfill({ json: full(e) }) : route.fulfill({ status: 404, json: { status: 404 } });
    }
    if (path === '/api/encounters' && req.method() === 'POST') {
      const { tokenId } = req.postDataJSON();
      let e = encs.find((x) => x.tokenId === tokenId);
      if (!e) {
        e = { id: `e-${encs.length + 1}`, patientId: 'p-1', patientName: 'Prakash Gulhane', patientNumber: 'SSH1/2627/000011', tokenId, facilityId: 'f',
          doctorName: 'Dr. Anjali Deshmukh', careStartedAt: new Date().toISOString(), startedBy: 'anjali', versions: [] };
        encs.push(e);
      }
      return route.fulfill({ status: 201, json: full(e) });
    }
    const note = path.match(/^\/api\/encounters\/([^/]+)\/note$/);
    if (note) {
      const e = encs.find((x) => x.id === note[1])!;
      const b = req.postDataJSON();
      const f = full(e);
      if (b.baseVersion !== (f.current?.version ?? 0)) return route.fulfill(problem('note-changed'));
      if (f.reasonNeeded && !b.reason) return route.fulfill(problem('reason-required'));
      if (f.signed && !b.sign) return route.fulfill(problem('amend-must-sign'));
      e.versions.push({ version: e.versions.length + 1, status: b.sign ? 'SIGNED' : 'DRAFT', text: b.text, writtenAt: new Date().toISOString(),
        writtenBy: 'anjali', writtenByName: 'Dr. Anjali Deshmukh', reason: b.reason });
      return route.fulfill({ json: full(e) });
    }
    const one = path.match(/^\/api\/encounters\/([^/]+)$/);
    if (one) { const e = encs.find((x) => x.id === one[1]); return e ? route.fulfill({ json: full(e) }) : route.fulfill({ status: 404, json: {} }); }
    return route.fulfill({ status: 404, json: {} });
  });
  return reg;
}
