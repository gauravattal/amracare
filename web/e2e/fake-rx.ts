// A pretend medicine list and prescriptions API for the DEV-031 browser tests. The real checks are tested in the
// backend (PrescriptionChecksTest, PrescriptionsIT); this one only knows a penicillin allergy and duplicate paracetamol.
import type { Page, Request } from '@playwright/test';

export interface FakeRx { requests: Request[] }
type Drug = Record<string, unknown> & { id: string; label: string; active: boolean; version: number; ingredients: string[]; classes: string[] };

const drug = (id: string, generic: string, form: string, strength: string, unit: string, ingredients: string[], classes: string[], extra = {}): Drug =>
  ({ id, genericName: generic, form, strength, doseUnit: unit, ingredients, classes, defaultRoute: 'ORAL', active: true, version: 1,
     label: `${generic} ${strength} ${form.toLowerCase()}`, ...extra });

export async function fakeRx(page: Page): Promise<FakeRx> {
  const reg: FakeRx = { requests: [] };
  const drugs: Drug[] = [
    drug('d-amox', 'Amoxicillin', 'SYRUP', '250 mg/5 ml', 'ML', ['amoxicillin'], ['penicillin', 'beta-lactam', 'antibiotic'],
      { mgPerUnit: 50, childMgPerKgDayMin: 25, childMgPerKgDayMax: 90, adultMaxMgDay: 3000 }),
    drug('d-dolo', 'Paracetamol', 'TABLET', '650 mg', 'TABLET', ['paracetamol'], ['analgesic'], { mgPerUnit: 650, adultMaxMgDay: 4000 }),
    drug('d-pcm', 'Paracetamol', 'SYRUP', '120 mg/5 ml', 'ML', ['paracetamol'], ['analgesic'], { mgPerUnit: 24 }),
    drug('d-cet', 'Cetirizine', 'TABLET', '10 mg', 'TABLET', ['cetirizine'], ['antihistamine'], { mgPerUnit: 10 }),
  ];
  const rx: Record<string, { id: string; versions: Record<string, unknown>[] }> = {};
  const shares: Record<string, Record<string, unknown>[]> = {};
  const share = (version: number, sentBy: string, messageStatus: string) => ({ version, language: 'mr', sentAt: new Date().toISOString(), sentBy,
    expiresAt: new Date(Date.now() + 30 * 86_400_000).toISOString(), messageStatus });
  const issuesFor = (items: Record<string, unknown>[]) => items.map((it, i) => {
    const d = drugs.find((x) => x.id === it.drugId)!;
    const issues: Record<string, unknown>[] = [];
    if (d.classes.includes('penicillin')) issues.push({ code: 'ALLERGY_CLASS', severity: 'STOP', subject: 'Penicillin' });
    const earlier = items.slice(0, i).map((x) => drugs.find((y) => y.id === x.drugId)!);
    const dup = earlier.find((x) => x.ingredients.some((g) => d.ingredients.includes(g)));
    if (dup) issues.push({ code: 'DUPLICATE_IN_PRESCRIPTION', severity: 'WARN', subject: dup.label });
    return { d, issues, needsOverride: issues.some((x) => x.severity === 'STOP') && !it.overrideReason };
  });
  const view = (encounterId: string) => {
    const r = rx[encounterId];
    const versions = [...r.versions].reverse();
    const signedCount = versions.filter((v) => v.status === 'SIGNED').length;
    return { id: r.id, encounterId, patientId: 'p-1', facilityId: 'f', state: signedCount === 0 ? 'DRAFT' : signedCount === 1 ? 'SIGNED' : 'REVISED',
      current: versions[0], signed: versions.find((v) => v.status === 'SIGNED'), versions, reasonNeeded: signedCount > 0 };
  };
  const problem = (code: string) => ({ status: 422, json: { status: 422, code, detail: code } });

  await page.route(/\/api\/(drugs|encounters\/[^/]+\/prescription)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    if (path === '/api/drugs' && req.method() === 'GET') {
      const q = (url.searchParams.get('q') ?? '').toLowerCase();
      const all = url.searchParams.get('includeInactive') === 'true';
      return route.fulfill({ json: drugs.filter((d) => (all || d.active) && (d.label.toLowerCase().includes(q) || d.ingredients.join(' ').includes(q))) });
    }
    if (path === '/api/drugs/starter') return route.fulfill({ json: { added: 37, alreadyThere: 4 } });
    if (path === '/api/drugs' && req.method() === 'POST') {
      const b = req.postDataJSON();
      const d = drug(`d-${drugs.length + 1}`, b.genericName, b.form, b.strength, b.doseUnit, b.ingredients.length ? b.ingredients.map((x: string) => x.toLowerCase()) : [b.genericName.toLowerCase()],
        b.classes.map((x: string) => x.toLowerCase()), { brandName: b.brandName, adultMaxMgDay: b.adultMaxMgDay, mgPerUnit: b.mgPerUnit });
      drugs.push(d);
      return route.fulfill({ status: 201, json: d });
    }
    const one = path.match(/^\/api\/drugs\/([^/]+)$/);
    if (one && req.method() === 'PUT') {
      const d = drugs.find((x) => x.id === one[1])!;
      const b = req.postDataJSON();
      if (b.version !== d.version) return route.fulfill(problem('drug-changed'));
      Object.assign(d, { active: b.active, version: d.version + 1, adultMaxMgDay: b.adultMaxMgDay });
      return route.fulfill({ json: d });
    }
    const doc = path.match(/^\/api\/encounters\/([^/]+)\/prescription\/(pdf|send|shares)$/);
    if (doc) {
      const [, enc, what] = doc;
      if (what === 'pdf') return route.fulfill({ status: 200, contentType: 'application/pdf', body: '%PDF-1.7 fake' });
      if (what === 'shares') return route.fulfill({ json: shares[enc] ?? [] });
      const v = (view(enc).signed as { version: number }).version;
      const x = share(v, 'anjali', 'queued');
      (shares[enc] ??= []).unshift(x);
      return route.fulfill({ json: x });
    }
    const m = path.match(/^\/api\/encounters\/([^/]+)\/prescription(\/check)?$/);
    if (m) {
      const enc = m[1];
      if (req.method() === 'GET') return rx[enc] ? route.fulfill({ json: view(enc) }) : route.fulfill({ status: 404, json: { status: 404 } });
      const b = req.postDataJSON();
      const found = issuesFor(b.items);
      if (m[2]) {
        return route.fulfill({ json: { weightKg: 12, weightAt: new Date().toISOString(), ageMonths: 40, allergies: ['Penicillin'],
          lines: found.map((f, i) => ({ line: i + 1, drugId: f.d.id, drugName: f.d.label, doseUnit: f.d.doseUnit, issues: f.issues, needsOverride: f.needsOverride })) } });
      }
      const current = rx[enc] ? view(enc) : null;
      if (b.baseVersion !== ((current?.current as { version: number } | undefined)?.version ?? 0)) return route.fulfill(problem('prescription-changed'));
      if (current?.signed && !b.reason) return route.fulfill(problem('reason-required'));
      if (b.sign && found.some((f) => f.needsOverride)) return route.fulfill(problem('override-required'));
      rx[enc] ??= { id: `rx-${enc}`, versions: [] };
      rx[enc].versions.push({ version: rx[enc].versions.length + 1, status: b.sign ? 'SIGNED' : 'DRAFT', writtenAt: new Date().toISOString(),
        writtenBy: 'anjali', writtenByName: 'Dr. Anjali Deshmukh', reason: b.reason, weightKg: 12,
        items: b.items.map((it: Record<string, unknown>, i: number) => ({ line: i + 1, drugId: it.drugId, drugName: found[i].d.label, form: found[i].d.form,
          strength: found[i].d.strength, ingredients: found[i].d.ingredients, dose: it.dose, doseUnit: found[i].d.doseUnit, frequency: it.frequency,
          durationDays: it.durationDays, route: 'ORAL', timing: it.timing ?? 'ANY', instructions: it.instructions, issues: found[i].issues,
          overrideReason: found[i].issues.some((x) => x.severity === 'STOP') ? it.overrideReason : undefined })) });
      if (b.sign) (shares[enc] ??= []).unshift(share(rx[enc].versions.length, 'system', 'skipped_no_app'));
      return route.fulfill({ json: view(enc) });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  return reg;
}
