// A pretend lab API for the DEV-033 browser tests. The real rules (file types, corrections, reviews, permissions) are
// tested in the backend (LabOrdersIT).
import type { Page, Request } from '@playwright/test';

export interface FakeLab { requests: Request[] }

export async function fakeLab(page: Page): Promise<FakeLab> {
  const reg: FakeLab = { requests: [] };
  const now = () => new Date().toISOString();
  const tests = [
    { id: 't-cbc', code: 'CBC', name: 'Complete blood count (CBC)', category: 'BLOOD', sample: 'EDTA blood', active: true, version: 1 },
    { id: 't-ns1', code: 'DENGUE-NS1', name: 'Dengue NS1 antigen', category: 'BLOOD', sample: 'Serum', active: true, version: 1 },
    { id: 't-xr', code: 'XR-CHEST', name: 'X-ray chest PA view', category: 'IMAGING', active: true, version: 1 },
  ];
  const orders: Record<string, Record<string, unknown>[]> = {};
  const pending = [
    { itemId: 'i-1', sampleId: 'A1B2C3D4E5', orderId: 'o-1', encounterId: 'e-x', patientId: 'p-7', patientName: 'Kiran Thakare', patientNumber: 'SSH1/2627/000071', testName: 'X-ray chest PA view',
      category: 'IMAGING', urgency: 'ROUTINE', orderedAt: '2026-12-18T04:00:00Z', orderedByName: 'Dr. Anjali Deshmukh' },
    { itemId: 'i-2', sampleId: 'B2C3D4E5F6', orderId: 'o-2', encounterId: 'e-y', patientId: 'p-8', patientName: 'Meena Raut', patientNumber: 'SSH1/2627/000072', testName: 'Dengue NS1 antigen',
      category: 'BLOOD', urgency: 'URGENT', note: 'Fever 4 days', orderedAt: '2026-12-18T05:00:00Z', orderedByName: 'Dr. Anjali Deshmukh' },
  ];
  let toReview = [
    { itemId: 'i-9', sampleId: 'C3D4E5F6A7', orderId: 'o-9', encounterId: 'e-z', patientId: 'p-9', patientName: 'Sunil Wankhade', patientNumber: 'SSH1/2627/000019', testName: 'Complete blood count (CBC)',
      category: 'BLOOD', urgency: 'ROUTINE', orderedAt: '2026-12-17T05:00:00Z', orderedByName: 'Dr. Anjali Deshmukh', resultId: 'r-9', abnormal: true,
      summary: 'Platelets 85,000', uploadedAt: '2026-12-18T03:00:00Z' },
  ];
  await page.route(/\/api\/(lab-tests|lab-work|lab-items|lab-results|encounters\/[^/]+\/lab-orders)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    if (path === '/api/lab-tests' && req.method() === 'GET') {
      const q = (url.searchParams.get('q') ?? '').toLowerCase();
      return route.fulfill({ json: tests.filter((x) => (url.searchParams.get('includeInactive') === 'true' || x.active) && (x.name.toLowerCase().includes(q) || x.code.toLowerCase().includes(q))) });
    }
    if (path === '/api/lab-tests/starter') return route.fulfill({ json: { added: 29, alreadyThere: 3 } });
    if (path === '/api/lab-tests' && req.method() === 'POST') { const b = req.postDataJSON(); const x = { id: `t-${tests.length}`, ...b, code: b.code.toUpperCase(), active: true, version: 1 }; tests.push(x); return route.fulfill({ status: 201, json: x }); }
    const upd = path.match(/^\/api\/lab-tests\/([^/]+)$/);
    if (upd) { const x = tests.find((y) => y.id === upd[1])!; Object.assign(x, { active: req.postDataJSON().active, version: x.version + 1 }); return route.fulfill({ json: x }); }
    if (path === '/api/lab-work/pending') return route.fulfill({ json: [...pending].sort((a, b) => (a.urgency === 'URGENT' ? -1 : 0) - (b.urgency === 'URGENT' ? -1 : 0)) });
    if (path === '/api/lab-work/to-review') return route.fulfill({ json: toReview });
    const file = path.match(/^\/api\/lab-results\/([^/]+)\/file$/);
    if (file) return route.fulfill({ status: 200, contentType: 'application/pdf', body: '%PDF-1.4 fake' });
    const review = path.match(/^\/api\/lab-results\/([^/]+)\/review$/);
    if (review) { toReview = toReview.filter((w) => w.resultId !== review[1]); return route.fulfill({ json: {} }); }
    const upload = path.match(/^\/api\/lab-items\/([^/]+)\/result$/);
    if (upload) { const i = pending.findIndex((w) => w.itemId === upload[1]); pending.splice(i, 1); return route.fulfill({ json: { id: upload[1], status: 'RESULTED', earlier: [] } }); }
    const cancel = path.match(/^\/api\/lab-items\/([^/]+)\/cancel$/);
    if (cancel) {
      for (const o of Object.values(orders).flat()) for (const it of o.items as Record<string, unknown>[]) if (it.id === cancel[1]) Object.assign(it, { status: 'CANCELLED', cancelledAt: now(), cancelReason: req.postDataJSON().reason });
      return route.fulfill({ json: {} });
    }
    const visit = path.match(/^\/api\/encounters\/([^/]+)\/lab-orders$/);
    if (visit) {
      const enc = visit[1];
      if (req.method() === 'GET') return route.fulfill({ json: orders[enc] ?? [] });
      const b = req.postDataJSON();
      const o = { id: `o-${Date.now()}`, encounterId: enc, patientId: 'p-1', urgency: b.urgency, note: b.note, orderedAt: now(), orderedByName: 'Dr. Anjali Deshmukh',
        items: b.testIds.map((id: string) => { const x = tests.find((y) => y.id === id)!; return { id: `it-${id}`, testId: id, testName: x.name, category: x.category, status: 'ORDERED', earlier: [] }; }) };
      (orders[enc] ??= []).push(o);
      return route.fulfill({ status: 201, json: o });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  return reg;
}
