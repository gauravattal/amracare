// A pretend billing server for the DEV-040 browser tests. Line arithmetic follows BillMath (prices include GST; taxable
// rounded half-up; CGST is half the GST rounded up; one round-off to the rupee), which BillMathTest checks in the backend.
import type { Page, Request } from '@playwright/test';

export interface FakeBilling { requests: Request[]; gatewayPays: (billId: string) => void }

const rupees = (p: number) => (p / 100).toFixed(2);
const paise = (s: string) => Math.round(Number(s) * 100);

export async function fakeBilling(page: Page, opts: { seedPaid?: boolean } = {}): Promise<FakeBilling> {
  const reg: FakeBilling = { requests: [], gatewayPays: () => undefined };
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
  // DEV-041 payments: kept per bill; a UPI payment waits until the pretend gateway pays it (fake-pay or gatewayPays)
  type Pay = { id: string; billId: string; number?: string; method: string; amount: string; status: string; cardReference?: string; creditNoteNumber?: string;
    gatewayOrderId?: string; gateway?: string; createdAt: string; createdName: string; failureReason?: string; atGateway?: boolean };
  type Ref = { id: string; billId?: string; noteId?: string; number: string; amount: string; reason: string; createdAt: string; createdName: string };
  const pays: Pay[] = [], refunds: Ref[] = [];
  const notes = [{ id: 'cn-1', number: 'CN/2627/000004', credit: '50.00', returnedAt: '2027-03-09T06:00:00Z', patientId: 'p-1' },
    { id: 'cn-2', number: 'CN/2627/000005', credit: '30.00', returnedAt: '2027-03-09T06:30:00Z', patientId: 'p-9' }];
  let receipts = 40, refundNo = 2;
  if (opts.seedPaid) pays.push({ id: 'py-0', billId: 'b-0', number: 'R/2627/000040', method: 'CASH', amount: '200.00', status: 'PAID', createdAt: '2027-03-09T05:10:00Z', createdName: 'Bina' });
  const sum = (xs: { amount: string }[]) => xs.reduce((a, x) => a + paise(x.amount), 0);
  const account = (b: Bill) => {
    const paid = sum(pays.filter((p) => p.billId === b.id && p.status === 'PAID')) - sum(refunds.filter((r) => r.billId === b.id));
    const due = b.status === 'FINAL' ? Math.max(0, paise(b.payable) - paid) : 0;
    const toRefund = b.status === 'CANCELLED' ? Math.max(0, paid) : b.status === 'FINAL' ? Math.max(0, paid - paise(b.payable)) : 0;
    const list = pays.filter((p) => p.billId === b.id).map(({ billId: _b, atGateway: _g, ...p }) => p);
    return { billId: b.id, billNumber: b.number, billStatus: b.status, payable: b.payable, paid: rupees(paid), due: rupees(due), toRefund: rupees(toRefund),
      pendingUpi: list.find((p) => p.status === 'PENDING'), payments: list, refunds: refunds.filter((r) => r.billId === b.id) };
  };
  const noteLeft = (n: typeof notes[number]) => paise(n.credit) - sum(pays.filter((p) => p.creditNoteNumber === n.number && p.status === 'PAID')) - sum(refunds.filter((r) => r.noteId === n.id));
  const view = (p: Pay) => { const { billId: _b, atGateway: _g, ...v } = p; return v; };
  const settle = (p: Pay) => { if (p.atGateway && p.status !== 'PAID') { p.status = 'PAID'; p.number = `R/2627/0000${++receipts}`; } };
  reg.gatewayPays = (billId) => { const p = pays.find((x) => x.billId === billId && x.method === 'UPI' && !x.atGateway); if (p) p.atGateway = true; };
  await page.route(/\/api\/(payments|credit-notes|patients\/[^/?]+\/credit-notes)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const path = new URL(req.url()).pathname;
    const pm = path.match(/^\/api\/patients\/([^/]+)\/credit-notes$/);
    if (pm) return route.fulfill({ json: notes.filter((n) => n.patientId === pm[1] && noteLeft(n) > 0).map((n) => ({ id: n.id, number: n.number, credit: n.credit, remaining: rupees(noteLeft(n)), returnedAt: n.returnedAt })) });
    const cm = path.match(/^\/api\/credit-notes\/([^/]+)\/refund$/);
    if (cm) {
      const n = notes.find((x) => x.id === cm[1])!, body = req.postDataJSON();
      if (paise(body.amount) > noteLeft(n)) return route.fulfill({ status: 422, json: { code: 'refund-too-big', status: 422 } });
      const r = { id: `rf-${refunds.length + 1}`, noteId: n.id, number: `RF/2627/00000${++refundNo}`, amount: Number(body.amount).toFixed(2), reason: body.reason, createdAt: '2027-03-10T06:00:00Z', createdName: 'Ajay' };
      refunds.push(r);
      return route.fulfill({ json: { ...r, creditNoteNumber: n.number } });
    }
    const m = path.match(/^\/api\/payments\/([^/]+)\/(check|cancel|fake-pay|receipt)$/);
    const p = m && pays.find((x) => x.id === m[1]);
    if (!m || !p) return route.fulfill({ status: 404, json: {} });
    if (m[2] === 'receipt') return route.fulfill({ contentType: 'text/html', body: `<!DOCTYPE html><html><body><h1>Receipt ${p.number}</h1></body></html>` });
    if (m[2] === 'fake-pay') { p.atGateway = true; return route.fulfill({ json: view(p) }); }
    settle(p);
    if (m[2] === 'cancel' && p.status === 'PENDING') { p.status = 'FAILED'; p.failureReason = `Stopped at the counter: ${req.postDataJSON().reason}`; }
    return route.fulfill({ json: view(p) });
  });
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
    const pm = path.match(/^\/api\/bills\/([^/]+)\/(account|refunds|payments\/(cash|card|upi|credit-note))$/);
    if (pm) {
      const b = bills.find((x) => x.id === pm[1])!, a = account(b);
      if (pm[2] === 'account') return route.fulfill({ json: a });
      const body = req.postDataJSON();
      if (pm[2] === 'refunds') {
        if (paise(body.amount) > paise(a.toRefund)) return route.fulfill({ status: 422, json: { code: 'refund-too-big', status: 422 } });
        const r = { id: `rf-${refunds.length + 1}`, billId: b.id, number: `RF/2627/00000${++refundNo}`, amount: Number(body.amount).toFixed(2), reason: body.reason, createdAt: '2027-03-10T06:00:00Z', createdName: 'Ajay' };
        refunds.push(r);
        return route.fulfill({ json: r });
      }
      if (b.status !== 'FINAL') return route.fulfill({ status: 422, json: { code: 'bill-not-final', status: 422 } });
      if (a.pendingUpi) return route.fulfill({ status: 422, json: { code: 'upi-pending', status: 422 } });
      const note = pm[3] === 'credit-note' ? notes.find((n) => n.id === body.creditNoteId)! : undefined;
      const amount = note ? Math.min(noteLeft(note), paise(a.due)) : paise(body.amount);
      if (amount > paise(a.due)) return route.fulfill({ status: 422, json: { code: 'more-than-due', status: 422 } });
      const upi = pm[3] === 'upi';
      const pay: Pay = { id: `py-${pays.length + 1}`, billId: b.id, method: upi ? 'UPI' : note ? 'CREDIT_NOTE' : pm[3].toUpperCase(), amount: rupees(amount),
        status: upi ? 'PENDING' : 'PAID', number: upi ? undefined : `R/2627/0000${++receipts}`, cardReference: body.cardReference, creditNoteNumber: note?.number,
        gatewayOrderId: upi ? `ACORDER${pays.length + 1}` : undefined, gateway: upi ? 'fake' : undefined, createdAt: '2027-03-10T06:00:00Z', createdName: 'Bina' };
      pays.push(pay);
      return route.fulfill({ json: upi ? { payment: view(pay), upiLink: `upi://pay?pa=amracare.test@fake&am=${pay.amount}&tr=${pay.gatewayOrderId}` } : view(pay) });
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
    if (m[2] === 'cancel') { b.status = 'CANCELLED'; b.cancelReason = body.reason; b.version++; return route.fulfill({ json: b }); }   // amounts stay as they were
    recompute(b);
    return route.fulfill({ json: b });
  });
  return reg;
}
