// A pretend billing server for the DEV-040 browser tests. Line arithmetic follows BillMath (prices include GST; taxable
// rounded half-up; CGST is half the GST rounded up; one round-off to the rupee), which BillMathTest checks in the backend.
import type { Page, Request } from '@playwright/test';

export interface FakeBilling { requests: Request[]; gatewayPays: (billId: string) => void }

const rupees = (p: number) => (p / 100).toFixed(2);
const paise = (s: string) => Math.round(Number(s) * 100);

export const DOCTORS = [{ id: 'dr-1', fullName: 'Dr Sneha Kale', specialty: 'Medicine', active: true, slotMinutes: 10, version: 0 }];

export async function fakeBilling(page: Page, opts: { seedPaid?: boolean; user?: string; canDiscount?: boolean; seedAdvance?: string; seedCredit?: boolean; seedRequest?: boolean } = {}): Promise<FakeBilling> {
  const reg: FakeBilling = { requests: [], gatewayPays: () => undefined };
  const charges = [
    { id: 'c-opd', code: 'OPD-CONSULT', name: 'OPD consultation', kind: 'CONSULTATION', price: '300.00', taxCategory: 'EXEMPT', sacCode: '999312', active: true, version: 1 },
    { id: 'c-copy', code: 'OTH-COPY', name: 'Copy of medical records (per page)', kind: 'OTHER', price: '10.00', taxCategory: 'GST_18', sacCode: '998439', active: true, version: 1 },
  ];
  const patient = { id: 'p-1', fullName: 'Sunita Wankhade', number: 'AMR1/26-27/000123', phone: '9822012345', ageEstimated: false, newborn: false, unknown: false };
  const meds = [{ dispensationLineId: 'dl-1', dispensationNumber: 'DSP/26-27/000009', dispensedAt: '2027-03-09T05:30:00Z', itemName: 'Amoxicillin 500 mg capsule',
    batchNo: 'AM9', qty: 15, unit: 'capsule', price: '105.00', gstRate: '12' }];
  type Line = { id: string; lineNo: number; source: string; chargeItemId?: string; dispensationLineId?: string; description: string; hsnSac?: string; qty: number;
    unitPrice: string; discount: string; amount: string; taxRate: string; taxable: string; cgst: string; sgst: string; doctorId?: string; doctorName?: string };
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
  // DEV-041/042 payments: every payment is a patient's; `alloc` moves money onto bills (negative moves it back to the balance)
  type Pay = { id: string; billId?: string; patientId: string; number?: string; method: string; amount: string; status: string; cardReference?: string; creditNoteNumber?: string;
    gatewayOrderId?: string; gateway?: string; createdAt: string; createdName: string; failureReason?: string; atGateway?: boolean };
  type Ref = { id: string; billId?: string; noteId?: string; patientId: string; number: string; amount: string; reason: string; createdAt: string; createdName: string; method: string;
    bankReference?: string };
  type Credit = { id: string; billId: string; kind: string; number?: string; amount: string; reason: string; status: string; requestedAt: string; requestedName: string;
    requestedBy: string; decidedName?: string };
  type Req = { id: string; patientId: string; amount: string; reason: string; accountName: string; accountNumber: string; ifsc: string; status: string;
    requestedAt: string; requestedName: string; requestedBy: string; refundNumber?: string; bankReference?: string };
  const pays: Pay[] = [], refunds: Ref[] = [], credits: Credit[] = [], requests: Req[] = [];
  const alloc: { payId: string; billId: string; amount: number; pid: string }[] = [];
  const notes = [{ id: 'cn-1', number: 'CN/2627/000004', credit: '50.00', returnedAt: '2027-03-09T06:00:00Z', patientId: 'p-1' },
    { id: 'cn-2', number: 'CN/2627/000005', credit: '30.00', returnedAt: '2027-03-09T06:30:00Z', patientId: 'p-9' }];
  let receipts = 40, refundNo = 2, creditNo = 0, cashLimit = 500000;
  const me = () => opts.user ?? 'bina';
  if (opts.seedPaid) {
    pays.push({ id: 'py-0', billId: 'b-0', patientId: 'p-9', number: 'R/2627/000040', method: 'CASH', amount: '200.00', status: 'PAID', createdAt: '2027-03-09T05:10:00Z', createdName: 'Bina' });
    alloc.push({ payId: 'py-0', billId: 'b-0', amount: 20000, pid: 'p-9' });
  }
  if (opts.seedAdvance) pays.push({ id: 'py-a', patientId: 'p-1', number: 'R/2627/000039', method: 'CASH', amount: opts.seedAdvance, status: 'PAID', createdAt: '2027-03-09T05:00:00Z', createdName: 'Rita' });
  if (opts.seedCredit) credits.push({ id: 'bcn-0', billId: 'b-0', kind: 'DISCOUNT', amount: '20.00', reason: 'Staff family', status: 'REQUESTED', requestedAt: '2027-03-09T06:00:00Z',
    requestedName: 'Bina', requestedBy: 'bina' });
  if (opts.seedRequest) requests.push({ id: 'rq-0', patientId: 'p-1', amount: '100.00', reason: 'Not admitted', accountName: 'Sunita Wankhade', accountNumber: '123456789012',
    ifsc: 'SBIN0001234', status: 'REQUESTED', requestedAt: '2027-03-09T06:00:00Z', requestedName: 'Omkar', requestedBy: 'omkar' });
  const sum = (xs: { amount: string }[]) => xs.reduce((a, x) => a + paise(x.amount), 0);
  const onBill = (id: string) => alloc.filter((x) => x.billId === id).reduce((a, x) => a + x.amount, 0);
  const credited = (id: string) => sum(credits.filter((c) => c.billId === id && c.status === 'APPROVED'));
  const net = (b: Bill) => paise(b.payable) - credited(b.id);
  const dueOf = (b: Bill) => (b.status === 'FINAL' ? Math.max(0, net(b) - onBill(b.id)) : 0);
  const balance = (pid: string) => sum(pays.filter((p) => p.patientId === pid && p.status === 'PAID'))
    - alloc.filter((x) => x.pid === pid).reduce((a, x) => a + x.amount, 0)
    - sum(refunds.filter((r) => r.patientId === pid && !r.noteId && !r.bankReference)) - sum(requests.filter((r) => r.patientId === pid && r.status !== 'REJECTED'));
  const useBalance = (b: Bill, most: number) => { const take = Math.min(most, balance(b.patientId), dueOf(b)); if (take > 0) alloc.push({ payId: 'balance', billId: b.id, amount: take, pid: b.patientId }); return take; };
  const creditView = (c: Credit) => ({ ...c, billNumber: bills.find((x) => x.id === c.billId)?.number, canDecide: c.status === 'REQUESTED' && c.requestedBy !== me() && !!opts.canDiscount });
  const reqView = (r: Req) => ({ ...r, patientName: 'Ramesh Patil', canDecide: r.status === 'REQUESTED' && r.requestedBy !== me() });
  const account = (b: Bill) => {
    const list = pays.filter((p) => p.billId === b.id).map(view);
    return { billId: b.id, billNumber: b.number, billStatus: b.status, payable: b.payable, paid: rupees(onBill(b.id)), due: rupees(dueOf(b)),
      toRefund: rupees(Math.max(0, balance(b.patientId))), pendingUpi: list.find((p) => p.status === 'PENDING'), payments: list,
      refunds: refunds.filter((r) => r.billId === b.id), credited: rupees(credited(b.id)), net: rupees(net(b)), creditNotes: credits.filter((c) => c.billId === b.id).map(creditView) };
  };
  const noteLeft = (n: typeof notes[number]) => paise(n.credit) - sum(pays.filter((p) => p.creditNoteNumber === n.number && p.status === 'PAID')) - sum(refunds.filter((r) => r.noteId === n.id));
  const view = (p: Pay) => {
    const { billId: _b, atGateway: _g, patientId: _p, ...v } = p;
    const used = alloc.filter((x) => x.payId === p.id).reduce((a, x) => a + x.amount, 0);
    return { ...v, billNumber: p.billId ? bills.find((x) => x.id === p.billId)?.number : undefined, unallocated: p.status === 'PAID' ? rupees(paise(p.amount) - used) : undefined };
  };
  const settle = (p: Pay) => {
    if (!p.atGateway || p.status === 'PAID') return;
    p.status = 'PAID'; p.number = `R/2627/0000${++receipts}`;
    const b = p.billId ? bills.find((x) => x.id === p.billId) : undefined;
    if (b) { const take = Math.min(paise(p.amount), dueOf(b)); if (take > 0) alloc.push({ payId: p.id, billId: b.id, amount: take, pid: b.patientId }); }
  };
  const newRefund = (pid: string, amount: string, reason: string, extra: Partial<Ref> = {}): Ref => {
    const r: Ref = { id: `rf-${refunds.length + 1}`, patientId: pid, number: `RF/2627/00000${++refundNo}`, amount: Number(amount).toFixed(2), reason, createdAt: '2027-03-10T06:00:00Z',
      createdName: 'Ajay', method: 'CASH', ...extra };
    refunds.push(r);
    return r;
  };
  const patientAccount = (pid: string) => {
    const open = bills.filter((b) => b.patientId === pid && b.status === 'FINAL' && dueOf(b) > 0)
      .map((b) => ({ billId: b.id, number: b.number, finalisedAt: '2027-03-09T05:00:00Z', net: rupees(net(b)), paid: rupees(onBill(b.id)), due: rupees(dueOf(b)) }));
    const list = pays.filter((p) => p.patientId === pid).map(view);
    return { patientId: pid, patientName: pid === 'p-9' ? 'Ramesh Patil' : patient.fullName, balance: rupees(Math.max(0, balance(pid))), cashRefundLimit: rupees(cashLimit),
      openBills: open, due: rupees(open.reduce((a, o) => a + paise(o.due), 0)), pendingUpi: list.find((p) => p.status === 'PENDING' && !p.billNumber), payments: list,
      refunds: refunds.filter((r) => r.patientId === pid), refundRequests: requests.filter((r) => r.patientId === pid).map(reqView) };
  };
  const err = (code: string) => ({ status: 422, json: { code, status: 422 } });
  reg.gatewayPays = (billId) => { const p = pays.find((x) => x.billId === billId && x.method === 'UPI' && !x.atGateway); if (p) p.atGateway = true; };
  await page.route(/\/api\/(payments|credit-notes|patients\/[^/?]+\/(credit-notes|account|advances|settle|refunds|refund-requests)|bill-credit-notes|refund-requests|refunds\/|billing\/settings)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const path = new URL(req.url()).pathname;
    const body = req.method() === 'GET' ? undefined : req.postDataJSON();
    if (path === '/api/billing/settings') { if (body) cashLimit = paise(body.cashRefundLimit); return route.fulfill({ json: { cashRefundLimit: rupees(cashLimit) } }); }
    if (path === '/api/bill-credit-notes') return route.fulfill({ json: credits.filter((c) => c.status === 'REQUESTED').map(creditView) });
    if (path === '/api/refund-requests') return route.fulfill({ json: requests.filter((r) => r.status === 'REQUESTED' || r.status === 'APPROVED').map(reqView) });
    const cd = path.match(/^\/api\/bill-credit-notes\/([^/]+)\/(approve|reject|print)$/);
    if (cd) {
      const c = credits.find((x) => x.id === cd[1])!;
      if (cd[2] === 'print') return route.fulfill({ contentType: 'text/html', body: `<!DOCTYPE html><html><body><h1>Credit note ${c.number}</h1></body></html>` });
      if (c.requestedBy === me()) return route.fulfill(err('approver-same-person'));
      c.status = cd[2] === 'approve' ? 'APPROVED' : 'REJECTED'; c.decidedName = 'Omkar';
      if (c.status === 'APPROVED') {
        c.number = `BCN/2627/00000${++creditNo}`;
        const b = bills.find((x) => x.id === c.billId)!, over = onBill(b.id) - net(b);
        if (over > 0) alloc.push({ payId: 'release', billId: b.id, amount: -over, pid: b.patientId });
      }
      return route.fulfill({ json: creditView(c) });
    }
    const rq = path.match(/^\/api\/refund-requests\/([^/]+)\/(approve|reject|transferred)$/);
    if (rq) {
      const r = requests.find((x) => x.id === rq[1])!;
      if (rq[2] === 'transferred') {
        if (r.status !== 'APPROVED') return route.fulfill(err('refund-not-approved'));
        const f = newRefund(r.patientId, r.amount, r.reason, { method: 'BANK_TRANSFER', bankReference: body.bankReference });
        r.status = 'PAID'; r.refundNumber = f.number; r.bankReference = body.bankReference;
      } else {
        if (r.requestedBy === me()) return route.fulfill(err('approver-same-person'));
        r.status = rq[2] === 'approve' ? 'APPROVED' : 'REJECTED';
      }
      return route.fulfill({ json: reqView(r) });
    }
    if (path.match(/^\/api\/refunds\/[^/]+\/voucher$/)) return route.fulfill({ contentType: 'text/html', body: '<!DOCTYPE html><html><body><h1>Refund voucher</h1></body></html>' });
    const pa = path.match(/^\/api\/patients\/([^/]+)\/(account|advances\/(cash|card|upi)|settle|refunds|refund-requests)$/);
    if (pa) {
      const pid = pa[1];
      if (pa[2] === 'account') return route.fulfill({ json: patientAccount(pid) });
      if (pa[3]) {
        const upi = pa[3] === 'upi';
        const pay: Pay = { id: `py-${pays.length + 1}`, patientId: pid, method: pa[3].toUpperCase(), amount: Number(body.amount).toFixed(2), status: upi ? 'PENDING' : 'PAID',
          number: upi ? undefined : `R/2627/0000${++receipts}`, cardReference: body.cardReference, gatewayOrderId: upi ? `ACORDER${pays.length + 1}` : undefined,
          gateway: upi ? 'fake' : undefined, createdAt: '2027-03-10T06:00:00Z', createdName: 'Bina' };
        pays.push(pay);
        return route.fulfill({ json: upi ? { payment: view(pay), upiLink: `upi://pay?pa=amracare.test@fake&am=${pay.amount}&tr=${pay.gatewayOrderId}` } : view(pay) });
      }
      if (pa[2] === 'settle') {
        let used = 0;
        for (const b of bills.filter((x) => x.patientId === pid && x.status === 'FINAL')) used += useBalance(b, Number.MAX_SAFE_INTEGER);
        if (used === 0) return route.fulfill(err('nothing-to-settle'));
        return route.fulfill({ json: { used: rupees(used), bills: patientAccount(pid).openBills } });
      }
      if (paise(body.amount) > balance(pid)) return route.fulfill(err('refund-too-big'));
      if (pa[2] === 'refunds') {
        if (paise(body.amount) > cashLimit) return route.fulfill(err('refund-needs-transfer'));
        return route.fulfill({ json: newRefund(pid, body.amount, body.reason, { billId: body.billId }) });
      }
      const r: Req = { id: `rq-${requests.length + 1}`, patientId: pid, amount: Number(body.amount).toFixed(2), reason: body.reason, accountName: body.accountName,
        accountNumber: body.accountNumber, ifsc: body.ifsc, status: 'REQUESTED', requestedAt: '2027-03-10T06:00:00Z', requestedName: 'Ajay', requestedBy: me() };
      requests.push(r);
      return route.fulfill({ json: reqView(r) });
    }
    const pm = path.match(/^\/api\/patients\/([^/]+)\/credit-notes$/);
    if (pm) return route.fulfill({ json: notes.filter((n) => n.patientId === pm[1] && noteLeft(n) > 0).map((n) => ({ id: n.id, number: n.number, credit: n.credit, remaining: rupees(noteLeft(n)), returnedAt: n.returnedAt })) });
    const cm = path.match(/^\/api\/credit-notes\/([^/]+)\/refund$/);
    if (cm) {
      const n = notes.find((x) => x.id === cm[1])!;
      if (paise(body.amount) > noteLeft(n)) return route.fulfill(err('refund-too-big'));
      return route.fulfill({ json: { ...newRefund(n.patientId, body.amount, body.reason, { noteId: n.id }), creditNoteNumber: n.number } });
    }
    const m = path.match(/^\/api\/payments\/([^/]+)\/(check|cancel|fake-pay|receipt)$/);
    const p = m && pays.find((x) => x.id === m[1]);
    if (!m || !p) return route.fulfill({ status: 404, json: {} });
    if (m[2] === 'receipt') return route.fulfill({ contentType: 'text/html', body: `<!DOCTYPE html><html><body><h1>Receipt ${p.number}</h1></body></html>` });
    if (m[2] === 'fake-pay') { p.atGateway = true; return route.fulfill({ json: view(p) }); }
    settle(p);
    if (m[2] === 'cancel' && p.status === 'PENDING') { p.status = 'FAILED'; p.failureReason = `Stopped at the counter: ${body.reason}`; }
    return route.fulfill({ json: view(p) });
  });
  await page.route(/\/api\/patients\?/, (route) => route.fulfill({ json: [patient] }));
  // DEV-075: the doctors a line can name
  await page.route('**/api/doctors*', (route) => route.fulfill({ json: DOCTORS }));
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
    const pm = path.match(/^\/api\/bills\/([^/]+)\/(account|refunds|credit-notes|payments\/(cash|card|upi|credit-note|balance))$/);
    if (pm) {
      const b = bills.find((x) => x.id === pm[1])!, a = account(b);
      if (pm[2] === 'account') return route.fulfill({ json: a });
      const body = req.postDataJSON();
      if (pm[2] === 'refunds') {
        if (paise(body.amount) > paise(a.toRefund)) return route.fulfill(err('refund-too-big'));
        return route.fulfill({ json: newRefund(b.patientId, body.amount, body.reason, { billId: b.id }) });
      }
      if (pm[2] === 'credit-notes') {
        if (paise(body.amount) > net(b)) return route.fulfill(err('credit-too-big'));
        const c: Credit = { id: `bcn-${credits.length + 1}`, billId: b.id, kind: 'DISCOUNT', amount: Number(body.amount).toFixed(2), reason: body.reason, status: 'REQUESTED',
          requestedAt: '2027-03-10T06:00:00Z', requestedName: 'Bina', requestedBy: me() };
        credits.push(c);
        return route.fulfill({ json: creditView(c) });
      }
      if (b.status !== 'FINAL') return route.fulfill(err('bill-not-final'));
      if (a.pendingUpi) return route.fulfill(err('upi-pending'));
      if (pm[3] === 'balance') { if (useBalance(b, body.amount ? paise(body.amount) : Number.MAX_SAFE_INTEGER) === 0) return route.fulfill(err('no-balance')); return route.fulfill({ json: account(b) }); }
      const note = pm[3] === 'credit-note' ? notes.find((n) => n.id === body.creditNoteId)! : undefined;
      const amount = note ? Math.min(noteLeft(note), paise(a.due)) : paise(body.amount);
      if (amount > paise(a.due)) return route.fulfill(err('more-than-due'));
      const upi = pm[3] === 'upi';
      const pay: Pay = { id: `py-${pays.length + 1}`, billId: b.id, patientId: b.patientId, method: upi ? 'UPI' : note ? 'CREDIT_NOTE' : pm[3].toUpperCase(), amount: rupees(amount),
        status: upi ? 'PENDING' : 'PAID', number: upi ? undefined : `R/2627/0000${++receipts}`, cardReference: body.cardReference, creditNoteNumber: note?.number,
        gatewayOrderId: upi ? `ACORDER${pays.length + 1}` : undefined, gateway: upi ? 'fake' : undefined, createdAt: '2027-03-10T06:00:00Z', createdName: 'Bina' };
      pays.push(pay);
      if (!upi) alloc.push({ payId: pay.id, billId: b.id, amount, pid: b.patientId });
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
        amount: rupees(amount), taxRate: c.taxCategory === 'EXEMPT' ? '0' : c.taxCategory.slice(4),
        ...(body.doctorId ? { doctorId: body.doctorId, doctorName: DOCTORS.find((d) => d.id === body.doctorId)?.fullName } : {}) });
    }
    if (m[2] === 'medicines') for (const id of body.dispensationLineIds) {
      const d = meds.find((x) => x.dispensationLineId === id)!;
      addLine(b, { source: 'DISPENSE', dispensationLineId: id, description: `${d.itemName} · ${d.batchNo} · ${d.qty} ${d.unit} (${d.dispensationNumber})`, hsnSac: '3004', qty: 1,
        unitPrice: d.price, discount: '0.00', amount: d.price, taxRate: d.gstRate });
    }
    if (m[3]) b.lines = b.lines.filter((l) => l.id !== m[3]);
    if (m[2] === 'finalise') { b.status = 'FINAL'; b.number = 'B/2627/000008'; }
    if (m[2] === 'cancel') {   // EC-43: a CANCEL credit note; what was paid goes to the patient's balance; the bill keeps its number and amounts
      b.status = 'CANCELLED'; b.cancelReason = body.reason; b.version++;
      credits.filter((c) => c.billId === b.id && c.status === 'REQUESTED').forEach((c) => { c.status = 'REJECTED'; });
      if (net(b) > 0) credits.push({ id: `bcn-${credits.length + 1}`, billId: b.id, kind: 'CANCEL', number: `BCN/2627/00000${++creditNo}`, amount: rupees(net(b)), reason: body.reason,
        status: 'APPROVED', requestedAt: '2027-03-10T06:00:00Z', requestedName: 'Ajay', requestedBy: me(), decidedName: 'Ajay' });
      const paid = onBill(b.id);
      if (paid > 0) alloc.push({ payId: 'release', billId: b.id, amount: -paid, pid: b.patientId });
      return route.fulfill({ json: b });
    }
    recompute(b);
    return route.fulfill({ json: b });
  });
  return reg;
}
