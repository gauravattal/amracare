// A pretend /api/patients for the DEV-022 Reception tests (Playwright route interception). It keeps patients in
// memory and answers like the server for the flows the screen uses. The real fuzzy and Marathi matching is tested in
// the backend (PatientNameKeyIT, PatientRegistrationIT) and end to end in qa/e2e; here each record lists the spellings
// that should find it.
import type { Page, Request } from '@playwright/test';

export interface FakePatient {
  id: string; number: string; fullName: string; sex: string; ageYears?: number; birthDate?: string; birthDateEstimated: boolean;
  phone?: string; phoneRelation?: string; locality?: string; preferredLanguage: string; allergies: string[]; unknown: boolean;
  newbornOfId?: string; mergedIntoId?: string; registeredAt: string; version: number; spellings?: string[];
  lacksCapacity?: boolean; capacityNote?: string;
}

/** DEV-023: a link as stored (made on patientId). */
export interface FakeLink {
  id: string; patientId: string; relatedPatientId?: string; name: string; phone?: string; relation: string; guardian: boolean;
  consentMethod?: string; identityChecked: boolean; endedAt?: string; endReason?: string; version: number; createdAt: string;
}

export interface FakeRegister { patients: FakePatient[]; links: FakeLink[]; requests: Request[] }

const INVERSE: Record<string, string> = { MOTHER: 'CHILD', FATHER: 'CHILD', PARENT: 'CHILD', CHILD: 'PARENT', GRANDPARENT: 'GRANDCHILD',
  GRANDCHILD: 'GRANDPARENT', SPOUSE: 'SPOUSE', SIBLING: 'SIBLING', RELATIVE: 'RELATIVE', LEGAL_GUARDIAN: 'OTHER', CAREGIVER: 'OTHER', OTHER: 'OTHER' };
const needsGuardian = (p: FakePatient) => !p.unknown && (!!p.lacksCapacity || (p.ageYears != null && p.ageYears < 18));

const thisYear = new Date().getFullYear();
let n = 100;
const next = (prefix: string) => `${prefix}/2627/${String(++n).padStart(6, '0')}`;

export function seedFamily(): FakePatient[] {
  const base = { birthDateEstimated: false, preferredLanguage: 'mr', allergies: [], unknown: false, registeredAt: '2026-11-02T05:30:00Z', version: 0 };
  return [
    { ...base, id: 'p-1', number: 'SSH1/2627/000011', fullName: 'Prakash Gulhane', sex: 'MALE', ageYears: 45, birthDate: '1981-06-02',
      phone: '+919800022001', phoneRelation: 'SELF', locality: 'Rajapeth' },
    { ...base, id: 'p-2', number: 'SSH1/2627/000012', fullName: 'Vandana Gulhane', sex: 'FEMALE', ageYears: 41, birthDate: '1985-01-01',
      birthDateEstimated: true, phone: '+919800022001', phoneRelation: 'SPOUSE', locality: 'Rajapeth', allergies: ['Penicillin'] },
    { ...base, id: 'p-3', number: 'SSH1/2627/000013', fullName: 'Aarav Gulhane', sex: 'MALE', ageYears: 9, birthDate: '2017-04-20',
      phone: '+919800022001', phoneRelation: 'PARENT', locality: 'Rajapeth' },
    { ...base, id: 'p-4', number: 'SSH1/2627/000014', fullName: 'Sunanda Wankhede', sex: 'FEMALE', ageYears: 52, birthDate: '1974-08-15',
      phone: '+919800044001', phoneRelation: 'SELF', locality: 'Camp', spellings: ['सुनंदा वानखडे', 'wankhade', 'wankhede'] },
  ];
}

let links: FakeLink[] = [];
const hasGuardian = (p: FakePatient) => links.some((l) => l.patientId === p.id && l.guardian && !l.endedAt);
const detail = (p: FakePatient) => ({ ...p, spellings: undefined, minor: p.ageYears != null && p.ageYears < 18,
  needsGuardian: needsGuardian(p), guardianMissing: needsGuardian(p) && !hasGuardian(p) });
const summary = (p: FakePatient, reasons?: string[]) => ({
  guardianMissing: needsGuardian(p) && !hasGuardian(p),
  id: p.id, number: p.number, fullName: p.fullName, sex: p.sex, ageYears: p.ageYears, ageEstimated: p.birthDateEstimated,
  phone: p.phone, locality: p.locality, unknown: p.unknown, newborn: !!p.newbornOfId, ...(reasons ? { reasons } : {}),
});
const digits = (s: string) => s.replace(/\D/g, '').replace(/^91(?=\d{10}$)/, '').replace(/^0(?=\d{10}$)/, '');
const matchesName = (p: FakePatient, q: string) => {
  const ql = q.toLowerCase().trim();
  return [p.fullName, ...(p.spellings ?? [])].some((s) => s.toLowerCase().includes(ql) || ql.includes(s.toLowerCase()) ||
    ql.split(/\s+/).some((w) => w.length >= 4 && s.toLowerCase().includes(w)));
};

export async function fakePatients(page: Page, patients: FakePatient[] = seedFamily()): Promise<FakeRegister> {
  const reg: FakeRegister = { patients, links: [], requests: [] };
  links = reg.links;
  const addLink = (patientId: string, b: Record<string, unknown>): FakeLink => {
    const other = b.relatedPatientId ? reg.patients.find((x) => x.id === b.relatedPatientId) : undefined;
    const l: FakeLink = { id: `l-${++n}`, patientId, relatedPatientId: other?.id, name: (other?.fullName ?? b.name) as string,
      phone: b.phone ? `+91${digits(b.phone as string)}` : other?.phone, relation: b.relation as string, guardian: !!b.guardian,
      consentMethod: b.consentMethod as string | undefined, identityChecked: !!b.consentMethod, version: 0, createdAt: new Date().toISOString() };
    reg.links.push(l);
    return l;
  };
  const view = (l: FakeLink, from: string) => {
    const reverse = l.patientId !== from;
    const owner = reg.patients.find((x) => x.id === l.patientId)!;
    const related = l.relatedPatientId ? reg.patients.find((x) => x.id === l.relatedPatientId) : undefined;
    return { id: l.id, patientId: l.patientId, reverse, guardian: l.guardian, consentMethod: l.consentMethod, identityChecked: l.identityChecked,
      appAccess: l.guardian && !l.endedAt && !!l.consentMethod && !!l.phone && needsGuardian(owner),
      relation: reverse ? INVERSE[l.relation] : l.relation, name: reverse ? owner.fullName : l.name,
      relatedPatientId: reverse ? owner.id : l.relatedPatientId, relatedNumber: reverse ? owner.number : related?.number,
      phone: reverse ? owner.phone : l.phone, endedAt: l.endedAt, endReason: l.endReason, version: l.version, createdAt: l.createdAt };
  };
  const live = () => reg.patients.filter((p) => !p.mergedIntoId);
  const problem = (status: number, code: string, detail: string) =>
    ({ status, contentType: 'application/problem+json', json: { status, code, detail, title: 'Cannot do this', requestId: 'r-test' } });
  const dupes = (b: { fullName?: string; sex?: string; phone?: string }) => live()
    .filter((p) => !p.unknown && ((b.fullName && matchesName(p, b.fullName)) || (b.phone && p.phone && digits(p.phone) === digits(b.phone))))
    .filter((p) => !b.sex || p.sex === b.sex)
    .map((p) => summary(p, [b.phone && p.phone && digits(p.phone) === digits(b.phone) ? 'same-phone' : 'similar-name', 'age-within-2-years']));

  await page.route(/\/api\/patients(\/|\?|$)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    const body = req.postData() ? JSON.parse(req.postData()!) : {};
    // DEV-045: a patient's privacy (tests of the privacy panel route it themselves)
    const pv = /^\/api\/patients\/([^/]+)\/privacy$/.exec(path);
    if (req.method() === 'GET' && pv) {
      const p = live().find((x) => x.id === pv[1]);
      return route.fulfill({ json: { patientId: pv[1], patientName: p?.fullName ?? '', hospital: 'Shree Sai Hospital', noticeVersion: 1, noticeGiven: true,
        restricted: false, consents: [{ purpose: 'CARE', state: 'GIVEN', noticeVersion: 1, noticeLang: 'mr' }, { purpose: 'MESSAGES', state: 'DEFAULT' },
          { purpose: 'OFFERS', state: 'NONE' }], history: [], requests: [] } });
    }
    if (req.method() === 'GET' && path === '/api/patients') {
      const q = url.searchParams.get('q') ?? '';
      const d = digits(q);
      const found = d.length >= 10 ? live().filter((p) => p.phone && digits(p.phone) === d)
        : live().filter((p) => p.number.startsWith(q) || matchesName(p, q));
      return route.fulfill({ json: found.map((p) => summary(p)) });
    }
    if (req.method() === 'POST' && path === '/api/patients/duplicates') return route.fulfill({ json: dupes(body) });
    if (req.method() === 'POST' && path === '/api/patients') {
      if (body.unknown) {
        const p: FakePatient = { id: `p-${++n}`, number: next('TMP1'), fullName: `Unknown ${body.sex === 'MALE' ? 'male' : body.sex === 'FEMALE' ? 'female' : 'person'}, about ${body.ageYears}`,
          sex: body.sex, ageYears: body.ageYears, birthDate: `${thisYear - body.ageYears}-01-01`, birthDateEstimated: true, preferredLanguage: 'mr',
          allergies: [], unknown: true, registeredAt: new Date().toISOString(), version: 0 };
        reg.patients.push(p);
        return route.fulfill({ status: 201, json: detail(p) });
      }
      const mother = body.newbornOfId ? reg.patients.find((p) => p.id === body.newbornOfId) : undefined;
      if (!mother && !body.confirmedNew && dupes(body).length) return route.fulfill(problem(422, 'possible-duplicates', 'This may be a patient who is already registered.'));
      const phone = body.phone ? `+91${digits(body.phone)}` : mother?.phone;
      const p: FakePatient = {
        id: `p-${++n}`, number: next('SSH1'), fullName: body.fullName || `Baby of ${mother?.fullName}`, sex: body.sex,
        ageYears: mother ? 0 : body.ageYears ?? (body.dateOfBirth ? thisYear - Number(body.dateOfBirth.slice(0, 4)) : undefined),
        birthDate: mother ? new Date().toISOString().slice(0, 10) : body.dateOfBirth ?? `${thisYear - body.ageYears}-01-01`,
        birthDateEstimated: !mother && body.ageYears != null, phone, phoneRelation: mother && !body.phone ? 'PARENT' : phone ? body.phoneRelation ?? 'SELF' : undefined,
        locality: body.locality, preferredLanguage: body.preferredLanguage ?? 'mr', allergies: body.allergies ?? [], unknown: false,
        newbornOfId: mother?.id, registeredAt: new Date().toISOString(), version: 0,
        lacksCapacity: !!body.lacksCapacity, capacityNote: body.capacityNote,
      };
      reg.patients.push(p);
      if (body.guardian) addLink(p.id, body.guardian);
      else if (mother) addLink(p.id, { relatedPatientId: mother.id, relation: 'MOTHER', guardian: (mother.ageYears ?? 18) >= 18 });
      return route.fulfill({ status: 201, json: detail(p) });
    }
    const lm = path.match(/^\/api\/patients\/([^/]+)\/links(?:\/([^/]+)\/(consent|end))?$/);
    if (lm) {
      const pid = lm[1];
      if (req.method() === 'GET') {
        const all = url.searchParams.get('includeEnded') === 'true';
        return route.fulfill({ json: reg.links.filter((l) => (l.patientId === pid || l.relatedPatientId === pid) && (all || !l.endedAt)).map((l) => view(l, pid)) });
      }
      if (!lm[2]) {
        const owner = reg.patients.find((x) => x.id === pid)!;
        if (body.guardian && !needsGuardian(owner)) return route.fulfill(problem(422, 'guardian-not-needed', 'This patient decides for themselves.'));
        return route.fulfill({ status: 201, json: view(addLink(pid, body), pid) });
      }
      const l = reg.links.find((x) => x.id === lm[2])!;
      if (lm[3] === 'consent') Object.assign(l, { consentMethod: body.method, identityChecked: true });
      else Object.assign(l, { endedAt: new Date().toISOString(), endReason: body.reason });
      l.version++;
      return route.fulfill({ json: view(l, pid) });
    }
    const m = path.match(/^\/api\/patients\/([^/]+)(\/(merge|unmerge))?$/);
    const p = m && reg.patients.find((x) => x.id === m[1]);
    if (!m || !p) return route.fulfill(problem(422, 'patient-not-found', 'That patient record was not found.'));
    if (req.method() === 'GET') return route.fulfill({ json: detail(p) });
    if (req.method() === 'PUT') {
      if (body.version !== p.version) return route.fulfill(problem(422, 'changed-by-someone-else', 'Someone else changed this record just now.'));
      Object.assign(p, { fullName: body.fullName, sex: body.sex, phone: body.phone ? `+91${digits(body.phone)}` : undefined,
        phoneRelation: body.phone ? body.phoneRelation : undefined, locality: body.locality, preferredLanguage: body.preferredLanguage,
        allergies: body.allergies ?? [], unknown: false, version: p.version + 1,
        lacksCapacity: body.lacksCapacity ?? p.lacksCapacity, capacityNote: body.lacksCapacity ? body.capacityNote : undefined,
        ...(body.ageYears != null ? { ageYears: body.ageYears, birthDateEstimated: true } : { birthDate: body.dateOfBirth, birthDateEstimated: false }) });
      return route.fulfill({ json: detail(p) });
    }
    if (m[3] === 'merge') { p.mergedIntoId = body.intoId; p.version++; return route.fulfill({ json: detail(p) }); }
    if (m[3] === 'unmerge') { p.mergedIntoId = undefined; p.version++; return route.fulfill({ json: detail(p) }); }
    return route.fulfill(problem(404, 'not-found', 'not faked'));
  });
  return reg;
}
