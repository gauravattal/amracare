// A pretend billing server for the DEV-040 browser tests. Line arithmetic follows BillMath (prices include GST; taxable
// rounded half-up; CGST is half the GST rounded up; one round-off to the rupee), which BillMathTest checks in the backend.
import type { Page, Request } from '@playwright/test';

export interface FakeBilling { requests: Request[] }

const rupees = (p: number) => (p / 100).toFixed(2);
const paise = (s: string) => Math.round(Number(s) * 100);

export async function fakeBilling(page: Page): Promise<FakeBilling> {
  const reg: FakeBilling = { requests: [] };
  const charges = [
    { id: 'c-opd', code: 'OPD-CONSULT', name: 'OPD consultation', kind: 'CONSULTATION', price: '300.00', taxCategory: 'EXEMPT', sacCode: '999312', active: true, version: 1 },
    { id: 'c-copy', code: 'OTH-COPY', name: 'Copy of medical records (per page)', kind: 'OTHER', price: '10.00', taxCategory: 'GST_18', sacCode: '998439', active: true, version: 1 },
  ];
  const patient = { id: 'p-1', fullName: 'Sunita Wankhade', number: 'AMR1/26-27/000123', phone: '9822012345', ageEstimated: false, newborn: false, unknown: false };
  const meds = [{ dispensationLineId: 'dl-1', dispensationNumber: 'DSP/26-27/000009', dispensedAt: '2027-03-09T05:30:00Z', itemName: 'Amoxicillin 500 mg capsule',
    batchNo: 'AM9', qty: 15, unit: 'capsule', price: '105.00', gstRate: '12' }];
  type Line = { id: string; lineNo: number; source: string; chargeItemId?: string; dispensationLineId?: string; description: string; hsnSac?: string; qty: number;
    unitPrice: string; discount: string; amount: string; taxRate: string; taxable: string; cgst: string; sgst: string };
  type Bill = { id: string; patientId: string; patientName: string; patientNumber: string; status: string; number?: string; lines: Line[]; taxSummary: unknown[];
    total: string; roundOff: string; payable: string; createdAt: string; createdName: string; version: number; cancelReason?: string };
  const bills: Bill[] = [{ id: 'b-0', patientId: 'p-9', patientName: 'Ramesh Patil', patientNumber: 'AMR1/26-27/000100', status: 'FINAL', number: 'B/2627/000007',
    lines: [], taxSummary: [], total: '200.00', roundOff: '0.00', payable: '200.00', createdAt: '2027-03-09T05:00:00Z', createdName: 'Bina', version: 2 }];
  const line = (amount: number, rate: number) => {
    const taxable = Math.round((amount * 100) / (100 + rate)), tax = amount - taxable, cgst = Math.ceil(tax / 2);
    return { taxable, cgst, sgst: tax - cgst };
  };
  const recompute = (b: Bill) => {
    const by = new Map<string, number[]>();
    let total = 0;
    for (const l of b.lines) {
      total += paise(l.amount);
      const s = by.get(l.taxRate) ?? [0, 0, 0, 0];
      s[0] += paise(l.taxable); s[1] += paise(l.cgst); s[2] += paise(l.sgst); s[3] += paise(l.amount);
      by.set(l.taxRate, s);
    }
    const rem = total % 100, ro = rem >= 50 ? 100 - rem : -rem;
    b.taxSummary = [...by.entries()].sort((x, y) => Number(x[0]) - Number(y[0])).map(([rate, s]) => ({ rate, taxable: rupees(s[0]), cgst: rupees(s[1]), sgst: rupees(s[2]), amount: rupees(s[3]) }));
    b.total = rupees(total); b.roundOff = ro > 0 ? `+${rupees(ro)}` : rupees(ro); b.payable = rupees(total + ro); b.version++;
  };
  const addLine = (b: Bill, l: Omit<Line, 'id' | 'lineNo' | 'taxable' | 'cgst' | 'sgst'>) => {
    const m = line(paise(l.amount), Number(l.taxRate));
    b.lines.push({ ...l, id: `bl-${b.lines.length + 1}`, lineNo: b.lines.length + 1, taxable: rupees(m.taxable), cgst: rupees(m.cgst), sgst: rupees(m.sgst) });
  };
  await page.route(/\/api\/patients\?/, (route) => route.fulfill({ json: [patient] }));
  await page.route(/\/api\/(charge-items|bills)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url()), path = url.pathname;
    if (path === '/api/charge-items' && req.method() === 'GET') return route.fulfill({ json: charges });
    if (path === '/api/charge-items') {
      const b = req.postDataJSON();
      const c = { id: `c-${charges.length + 1}`, ...b, code: b.code.toUpperCase(), price: Number(b.price).toFixed(2), active: true, version: 1 };
      charges.push(c);
      return route.fulfill({ status: 201, json: c });
    }
    if (path === '/api/charge-items/starter') return route.fulfill({ json: { added: 8, alreadyThere: 2 } });
    if (path === '/api/bills/unbilled-medicines') return route.fulfill({ json: meds.filter((m) => !bills.some((b) => b.status !== 'CANCELLED' && b.lines.some((l) => l.dispensationLineId === m.dispensationLineId))) });
    if (path === '/api/bills' && req.method() === 'GET') return route.fulfill({ json: bills });
    if (path === '/api/bills') {
      const b: Bill = { id: `b-${bills.length}`, patientId: patient.id, patientName: patient.fullName, patientNumber: patient.number, status: 'DRAFT', lines: [], taxSummary: [],
        total: '0.00', roundOff: '0.00', payable: '0.00', createdAt: '2027-03-10T05:00:00Z', createdName: 'Bina', version: 1 };
      bills.unshift(b);
      return route.fulfill({ status: 201, json: b });
    }
    const m = path.match(/^\/api\/bills\/([^/]+)(?:\/(charges|medicines|finalise|cancel|print|lines\/([^/]+)\/remove))?$/);
    if (!m) return route.fulfill({ status: 404, json: {} });
    const b = bills.find((x) => x.id === m[1])!;
    if (!m[2]) return route.fulfill({ json: b });
    if (m[2] === 'print') return route.fulfill({ contentType: 'text/html', body: `<!DOCTYPE html><html><body><h1>${b.number ?? 'Draft bill'}</h1></body></html>` });
    const body = req.postDataJSON();
    if (body.version !== b.version) return route.fulfill({ status: 422, json: { code: 'bill-changed', status: 422 } });
    if (m[2] === 'charges') {
      const c = charges.find((x) => x.id === body.chargeItemId)!;
      const amount = paise(c.price) * body.qty - (body.discount ? paise(body.discount) : 0);
      addLine(b, { source: 'CHARGE', chargeItemId: c.id, description: c.name, hsnSac: c.sacCode, qty: body.qty, unitPrice: c.price, discount: body.discount ? Number(body.discount).toFixed(2) : '0.00',
        amount: rupees(amount), taxRate: c.taxCategory === 'EXEMPT' ? '0' : c.taxCategory.slice(4) });
    }
    if (m[2] === 'medicines') for (const id of body.dispensationLineIds) {
      const d = meds.find((x) => x.dispensationLineId === id)!;
      addLine(b, { source: 'DISPENSE', dispensationLineId: id, description: `${d.itemName} · ${d.batchNo} · ${d.qty} ${d.unit} (${d.dispensationNumber})`, hsnSac: '3004', qty: 1,
        unitPrice: d.price, discount: '0.00', amount: d.price, taxRate: d.gstRate });
    }
    if (m[3]) b.lines = b.lines.filter((l) => l.id !== m[3]);
    if (m[2] === 'finalise') { b.status = 'FINAL'; b.number = 'B/2627/000008'; }
    if (m[2] === 'cancel') { b.status = 'CANCELLED'; b.cancelReason = body.reason; }
    recompute(b);
    return route.fulfill({ json: b });
  });
  return reg;
}
