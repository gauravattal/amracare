// A pretend item master and stock ledger for the DEV-034 and DEV-036 browser tests; conversions follow the same rules as PackMath (tested in the
// backend by PackMathTest and StockItemsIT).
import type { Page, Request } from '@playwright/test';

export interface FakeStock { requests: Request[] }
type Item = Record<string, unknown> & { id: string; name: string; packs: { id: string; name: string; units: number; active: boolean }[]; batches: Record<string, unknown>[] };

export async function fakeStock(page: Page): Promise<FakeStock> {
  const reg: FakeStock = { requests: [] };
  const items: Item[] = [
    { id: 's-amox', drugId: 'd-amox', name: 'Amoxicillin 500 mg capsule', kind: 'MEDICINE', baseUnit: 'CAPSULE', allowLoose: true, schedule: 'H', hsnCode: '3004',
      gstRate: 5, active: true, version: 1, packs: [{ id: 'p-strip', name: 'Strip', units: 10, active: true }, { id: 'p-box', name: 'Box', units: 100, active: true }], batches: [] },
    { id: 's-pcm', drugId: 'd-pcm', name: 'Paracetamol 250 mg/5 ml syrup', kind: 'MEDICINE', baseUnit: 'BOTTLE', allowLoose: false, schedule: 'NONE', hsnCode: '3004',
      gstRate: 5, active: true, version: 1, packs: [{ id: 'p-bottle', name: 'Bottle', units: 1, active: true }], batches: [] },
  ];
  const locations = [{ id: 'l-1', facilityId: 'f', name: 'Main store', kind: 'STORE', active: true, version: 1 },
    { id: 'l-2', facilityId: 'f', name: 'Pharmacy counter', kind: 'DISPENSARY', active: true, version: 1 }];
  const bal = new Map<string, number>();   // `${location}|${batch}` → units
  const pending = [{ id: 'pi-1', locationId: 'l-1', locationName: 'Main store', itemId: 's-amox', itemName: 'Amoxicillin 500 mg capsule', qty: 4,
    reason: 'Ward 3 night', flaggedAt: '2027-03-10T05:30:00Z', flaggedName: 'Nina Nurse' }];
  const findBatch = (id: string) => { for (const it of items) { const b = it.batches.find((x) => x.id === id); if (b) return { it, b }; } return null; };
  const parts = (it: Item, units: number) => {
    let left = units;
    const out: { pack?: string; count: number }[] = [];
    for (const p of [...it.packs].filter((x) => x.units > 1).sort((a, c) => c.units - a.units)) { const n = Math.floor(left / p.units); if (n) { out.push({ pack: p.name, count: n }); left -= n * p.units; } }
    if (left > 0 || out.length === 0) out.push({ count: left });
    return out;
  };
  const move = (loc: string, batch: string, qty: number) => {
    const k = `${loc}|${batch}`, after = (bal.get(k) ?? 0) + qty;
    bal.set(k, after);
    return { id: `m-${Date.now()}-${loc}`, locationId: loc, batchId: batch, qty, balanceAfter: after };
  };
  // DEV-039 reorder levels, list and alerts
  type Lvl = { itemId: string; itemName: string; baseUnit: string; minUnits: number; targetUnits: number; orderPackId: string; orderPackName: string; orderPackUnits: number };
  const levels = new Map<string, Lvl>();
  const onHand = (item: string) => [...bal.entries()].filter(([k]) => findBatch(k.split('|')[1])?.it.id === item).reduce((n, [, q]) => n + q, 0);
  const low = () => [...levels.values()].filter((l) => l.minUnits > 0 && onHand(l.itemId) <= l.minUnits);
  await page.route(/\/api\/purchase-orders$/, async (route) => {
    reg.requests.push(route.request());
    const b = route.request().postDataJSON();
    return route.fulfill({ status: 201, json: { id: 'po-1', number: 'PO/26-27/000001', supplierId: b.supplierId, supplierName: 'Amravati Medical Agencies', status: 'ORDERED',
      orderedAt: '2027-03-10T05:00:00Z', orderedName: 'Pankaj', version: 1, lines: [] } });
  });
  const short = () => ({ status: 422, json: { code: 'stock-insufficient', status: 422, title: 'Cannot do this' } });
  const suppliers: Record<string, unknown>[] = [{ id: 'su-1', name: 'Amravati Medical Agencies', gstin: '27AAPFU0939F1ZV', phone: '9822000000', active: true, version: 1 }];
  const grns: Record<string, unknown>[] = [];
  await page.route(/\/api\/(suppliers|grns)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const path = new URL(req.url()).pathname;
    if (path === '/api/suppliers' && req.method() === 'GET') return route.fulfill({ json: suppliers });
    if (path === '/api/suppliers') { const s = { id: `su-${suppliers.length + 1}`, ...req.postDataJSON(), active: true, version: 1 }; suppliers.push(s); return route.fulfill({ status: 201, json: s }); }
    if (path === '/api/grns' && req.method() === 'GET') return route.fulfill({ json: grns });
    if (path === '/api/grns') {
      const b = req.postDataJSON();
      if (b.invoiceNo === 'DUP-1') return route.fulfill({ status: 422, json: { code: 'invoice-received', status: 422 } });
      const lines = b.lines.map((l: Record<string, unknown>, i: number) => {
        const { it, b: batch } = { it: items.find((x) => x.id === l.itemId)!, b: null };
        const p = it.packs.find((x) => x.id === l.packId)!;
        return { lineNo: i + 1, itemId: it.id, itemName: it.name, batchId: `b-${i}`, batchNo: String(l.batchNo).toUpperCase(), expiryMonth: l.expiry, mrp: Number(l.mrp).toFixed(2),
          mrpPackName: it.packs.find((x) => x.id === l.mrpPackId)!.name, packName: p.name, qtyPacks: l.qtyPacks, freePacks: l.freePacks, units: Number(l.qtyPacks) * p.units,
          freeUnits: Number(l.freePacks) * p.units, rate: l.rate, discountPct: l.discountPct ?? '0', gstRate: l.gstRate, amount: '1512.00', unitCost: '3.78', batch };
      });
      const g = { id: `g-${grns.length + 1}`, number: `GRN/26-27/00000${grns.length + 1}`, supplierId: b.supplierId, supplierName: 'Amravati Medical Agencies',
        locationId: b.locationId, locationName: 'Main store', invoiceNo: b.invoiceNo, invoiceDate: b.invoiceDate, total: '1512.00', receivedAt: '2027-03-10T05:30:00Z',
        receivedName: 'Pankaj', labelCount: lines.reduce((n: number, l: { qtyPacks: number; freePacks: number }) => n + l.qtyPacks + l.freePacks, 0), lines };
      grns.unshift(g);
      return route.fulfill({ status: 201, json: g });
    }
    const lab = path.match(/^\/api\/grns\/([^/]+)\/labels$/);
    if (lab) return route.fulfill({ contentType: 'text/html', body: '<!DOCTYPE html><html><body><div class="label">Amoxicillin</div></body></html>' });
    return route.fulfill({ status: 404, json: {} });
  });
  await page.route(/\/api\/stock\//, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    if (path === '/api/stock/pending') return route.fulfill({ json: pending });
    if (path === '/api/stock/reorder-levels') return route.fulfill({ json: [...levels.values()].filter((l) => l.minUnits > 0) });
    if (path === '/api/stock/alerts') return route.fulfill({ json: { expiryAlertDays: 90, expired: [], expiring: [],
      lowStock: low().map((l) => ({ itemId: l.itemId, itemName: l.itemName, baseUnit: l.baseUnit, onHand: onHand(l.itemId), minUnits: l.minUnits })) } });
    if (path === '/api/stock/reorder-list') {
      const lines = low().map((l) => ({ ...l, onHand: onHand(l.itemId), orderPacks: Math.max(1, Math.ceil((l.targetUnits - onHand(l.itemId)) / l.orderPackUnits)), used30Days: 0, lastRate: '500.00' }));
      return route.fulfill({ json: lines.length ? [{ supplierId: 'su-1', supplierName: 'Amravati Medical Agencies', supplierPhone: '9822000000', lines }] : [] });
    }
    if (path === '/api/stock/available') {
      const loc = url.searchParams.get('locationId'), item = url.searchParams.get('itemId');
      const rows = [...bal.entries()].filter(([k, q]) => k.startsWith(`${loc}|`) && q > 0).map(([k, q]) => ({ ...findBatch(k.split('|')[1])!, q }))
        .filter((x) => x.it.id === item && !x.b.expired && !x.b.recalled)
        .map(({ it, b, q }) => ({ locationId: loc, locationName: 'Main store', itemId: it.id, itemName: it.name, baseUnit: it.baseUnit, batchId: b.id, batchNo: b.batchNo,
          expiryDate: b.expiryDate, expired: false, qty: q, parts: parts(it, q), mrp: b.mrp, mrpPackName: b.mrpPackName, unitPrice: b.unitPrice, recalled: false, quarantine: false }));
      return route.fulfill({ json: rows });
    }
    if (path === '/api/stock/quarantine-expired') return route.fulfill({ json: { batches: 0, units: 0 } });
    if (path === '/api/stock/balances') {
      const loc = url.searchParams.get('locationId');
      const rows = [...bal.entries()].filter(([k, q]) => k.startsWith(`${loc}|`) && q > 0).map(([k, q]) => {
        const { it, b } = findBatch(k.split('|')[1])!;
        const l = locations.find((x) => x.id === loc)!;
        return { locationId: loc, locationName: l.name, itemId: it.id, itemName: it.name, baseUnit: it.baseUnit, batchId: b.id, batchNo: b.batchNo,
          expiryDate: b.expiryDate, expired: Boolean(b.expired), qty: q, parts: parts(it, q), mrp: b.mrp, mrpPackName: b.mrpPackName, unitPrice: b.unitPrice,
          recalled: Boolean(b.recalled), quarantine: l.kind === 'QUARANTINE' };
      });
      return route.fulfill({ json: rows });
    }
    const b = req.postDataJSON();
    if (path === '/api/stock/receive') return route.fulfill({ json: { groupId: 'g', movements: [move(b.locationId, b.batchId, b.qty)], pendingQty: 0 } });
    if (path === '/api/stock/issue') {
      if ((bal.get(`${b.locationId}|${b.batchId}`) ?? 0) < b.qty) return route.fulfill(short());
      return route.fulfill({ json: { groupId: 'g', movements: [move(b.locationId, b.batchId, -b.qty)], pendingQty: 0 } });
    }
    if (path === '/api/stock/adjust') {
      if (b.delta === 0) return route.fulfill({ status: 422, json: { code: 'no-change', status: 422 } });
      if ((bal.get(`${b.locationId}|${b.batchId}`) ?? 0) + b.delta < 0) return route.fulfill(short());
      return route.fulfill({ json: { groupId: 'g', movements: [move(b.locationId, b.batchId, b.delta)], pendingQty: 0 } });
    }
    if (path === '/api/stock/transfer') {
      if ((bal.get(`${b.fromLocationId}|${b.batchId}`) ?? 0) < b.qty) return route.fulfill(short());
      return route.fulfill({ json: { groupId: 'g', movements: [move(b.fromLocationId, b.batchId, -b.qty), move(b.toLocationId, b.batchId, b.qty)], pendingQty: 0 } });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  const paise = (s: string) => Math.round(Number(s) * 100);
  const rupees = (p: number) => (p / 100).toFixed(2);
  await page.route(/\/api\/(stock-items|stock-packs|stock-locations)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const url = new URL(req.url());
    const path = url.pathname;
    if (path === '/api/stock-items' && req.method() === 'GET') {
      const q = (url.searchParams.get('q') ?? '').toLowerCase();
      return route.fulfill({ json: items.filter((i) => i.name.toLowerCase().includes(q)) });
    }
    const rl = path.match(/^\/api\/stock-items\/([^/]+)\/reorder-level$/);
    if (rl) {
      const b = req.postDataJSON();
      const it = items.find((i) => i.id === rl[1])!;
      const p = it.packs.find((x) => x.id === b.orderPackId)!;
      levels.set(it.id, { itemId: it.id, itemName: it.name, baseUnit: it.baseUnit, minUnits: b.minUnits, targetUnits: b.targetUnits, orderPackId: p.id, orderPackName: p.name, orderPackUnits: p.units });
      return route.fulfill({ json: levels.get(it.id) });
    }
    const bc = path.match(/^\/api\/stock-items\/by-barcode\/(.+)$/);
    if (bc) { const it = items.find((i) => i.packs.some((p) => (p as { barcode?: string }).barcode === bc[1])); return it ? route.fulfill({ json: it }) : route.fulfill({ status: 404, json: { code: 'stock-item-not-found' } }); }
    if (path === '/api/stock-items/from-medicines') return route.fulfill({ json: { added: 39, alreadyThere: 2 } });
    if (path === '/api/stock-items' && req.method() === 'POST') {
      const b = req.postDataJSON();
      const it: Item = { id: `s-${items.length}`, ...b, active: true, version: 1, schedule: 'NONE', batches: [],
        packs: b.packs.map((p: { name: string; units: number }, i: number) => ({ id: `p-n${i}`, ...p, active: true })) };
      items.push(it);
      return route.fulfill({ status: 201, json: it });
    }
    const m = path.match(/^\/api\/stock-items\/([^/]+)\/(packs|batches|convert)$/);
    if (m) {
      const it = items.find((i) => i.id === m[1])!;
      if (m[2] === 'packs') { const b = req.postDataJSON(); it.packs.push({ id: `p-${Date.now()}`, ...b, active: true }); it.packs.sort((a, c) => a.units - c.units); return route.fulfill({ json: it }); }
      if (m[2] === 'batches') {
        const b = req.postDataJSON();
        const p = it.packs.find((x) => x.id === b.mrpPackId)!;
        const [y, mo] = b.expiry.split('-').map(Number);
        it.batches.push({ id: `b-${Date.now()}`, batchNo: b.batchNo.toUpperCase(), expiryDate: new Date(Date.UTC(y, mo, 0)).toISOString().slice(0, 10), expiryMonth: b.expiry,
          mrp: rupees(paise(b.mrp)), mrpPackId: p.id, mrpPackName: p.name, unitPrice: rupees(Math.floor(paise(b.mrp) / p.units)), expired: false });
        return route.fulfill({ json: it });
      }
      const qty = Number(url.searchParams.get('qty'));
      const pack = it.packs.find((x) => x.id === url.searchParams.get('packId'));
      const units = pack ? qty * pack.units : qty;
      let left = units;
      const parts: { pack?: string; count: number }[] = [];
      for (const p of [...it.packs].filter((x) => x.units > 1).sort((a, c) => c.units - a.units)) { const n = Math.floor(left / p.units); if (n) { parts.push({ pack: p.name, count: n }); left -= n * p.units; } }
      if (left > 0 || parts.length === 0) parts.push({ count: left });
      const batch = it.batches.find((b) => b.id === url.searchParams.get('batchId'));
      let price: string | undefined;
      if (batch) { const mp = it.packs.find((x) => x.id === batch.mrpPackId)!; const mrp = paise(String(batch.mrp)); price = rupees(Math.floor(units / mp.units) * mrp + (units % mp.units) * Math.floor(mrp / mp.units)); }
      const smallest = Math.min(...it.packs.map((p) => p.units));
      return route.fulfill({ json: { units, parts, whole: it.allowLoose || units % smallest === 0, price, unitPrice: batch?.unitPrice } });
    }
    if (path === '/api/stock-locations' && req.method() === 'GET') return route.fulfill({ json: locations });
    if (path === '/api/stock-locations' && req.method() === 'POST') { const b = req.postDataJSON(); const l = { id: `l-${locations.length + 1}`, facilityId: 'f', ...b, active: true, version: 1 }; locations.push(l); return route.fulfill({ status: 201, json: l }); }
    const loc = path.match(/^\/api\/stock-locations\/([^/]+)$/);
    if (loc) { const l = locations.find((x) => x.id === loc[1])!; Object.assign(l, { active: req.postDataJSON().active, version: l.version + 1 }); return route.fulfill({ json: l }); }
    return route.fulfill({ status: 404, json: {} });
  });
  // DEV-037 dispensing
  const rx = { prescriptionId: 'rx-1', version: 2, signedAt: '2027-03-10T05:00:00Z', reason: 'Fewer days', patientId: 'p-1', patientName: 'Sunita Wankhade',
    patientNumber: 'AMR1/26-27/000123', doctorName: 'Dr. Sneha Kale', dispensedVersion: 1, changedAfterDispensing: true,
    lines: [{ line: 1, drugId: 'd-amox', drugName: 'Amoxicillin 500 mg capsule', form: 'CAPSULE', strength: '500 mg', dose: 1, doseUnit: 'CAPSULE', frequency: 'TDS',
      durationDays: 5, stockItemId: 's-amox', stockItemName: 'Amoxicillin 500 mg capsule', baseUnit: 'CAPSULE', allowLoose: true, suggestedQty: 15, dispensedQty: 0 }] };
  const alerts = [{ id: 'al-1', prescriptionId: 'rx-1', patientName: 'Sunita Wankhade', newVersion: 2, dispensedVersion: 1, reason: 'Fewer days', createdAt: '2027-03-10T05:10:00Z' }];
  const writeOffs: Record<string, unknown>[] = [{ id: 'w-0', locationId: 'l-1', locationName: 'Main store', itemId: 's-pcm', itemName: 'Paracetamol 250 mg/5 ml syrup',
    batchId: 'b-sy1', batchNo: 'SY1', qty: 2, reason: 'Bottle broken', requestedAt: '2027-03-10T04:00:00Z', requestedName: 'Pankaj', status: 'PENDING' }];
  // DEV-038 returns, counts, setting
  const returnable = { dispensationId: 'ds-9', number: 'DSP/26-27/000009', dispensedAt: '2027-03-09T05:30:00Z', patientName: 'Sunita Wankhade', lastReturnDay: '2027-03-16',
    withinWindow: true, lines: [{ dispensationLineId: 'dl-1', itemId: 's-amox', itemName: 'Amoxicillin 500 mg capsule', batchId: 'b-x', batchNo: 'AM9', expiryMonth: '2028-06',
      baseUnit: 'CAPSULE', qty: 25, returned: 0, price: '175.00', sealedPackUnits: 10, sealedPackName: 'Strip', restockable: true }] };
  const counts: Record<string, unknown>[] = [{ id: 'sc-0', locationId: 'l-2', locationName: 'Pharmacy counter', status: 'SUBMITTED', startedAt: '2027-03-10T04:00:00Z',
    startedName: 'Pankaj', submittedAt: '2027-03-10T04:30:00Z', submittedName: 'Pankaj', version: 2,
    lines: [{ id: 'cl-0', itemId: 's-pcm', itemName: 'Paracetamol 250 mg/5 ml syrup', batchId: 'b-sy1', batchNo: 'SY1', expiryMonth: '2028-01', baseUnit: 'BOTTLE', expected: 12, counted: 11, difference: -1 }] }];
  let windowDays = 7;
  await page.route(/\/api\/(dispense-queue|dispense-alerts|dispensations|h1-register|write-offs|stock-batches|dispense-returns|stock-counts|pharmacy-setting)/, async (route) => {
    const req = route.request();
    reg.requests.push(req);
    const path = new URL(req.url()).pathname;
    if (path === '/api/pharmacy-setting') { if (req.method() === 'PUT') windowDays = req.postDataJSON().returnWindowDays; return route.fulfill({ json: { returnWindowDays: windowDays, expiryAlertDays: 90 } }); }
    if (path === '/api/dispense-returns/returnable') return route.fulfill({ json: returnable });
    if (path === '/api/dispense-returns' && req.method() === 'POST') return route.fulfill({ status: 201, json: { id: 'cn-1', number: 'CN/26-27/000001', dispensationId: 'ds-9',
      dispensationNumber: 'DSP/26-27/000009', patientName: 'Sunita Wankhade', locationName: 'Main store', credit: '140.00', reason: req.postDataJSON().reason,
      returnedAt: '2027-03-10T06:00:00Z', returnedName: 'Pankaj', lines: [] } });
    if (path === '/api/dispense-returns/cn-1/credit-note') return route.fulfill({ contentType: 'text/html', body: '<!DOCTYPE html><html><body><h1>Credit note CN/26-27/000001</h1></body></html>' });
    if (path === '/api/stock-counts' && req.method() === 'GET') return route.fulfill({ json: counts });
    if (path === '/api/stock-counts') {
      const l = locations.find((x) => x.id === req.postDataJSON().locationId)!;
      const lines = [...bal.entries()].filter(([k, q]) => k.startsWith(`${l.id}|`) && q > 0).map(([k], i) => {
        const { it, b } = findBatch(k.split('|')[1])!;
        return { id: `cl-n${i}`, itemId: it.id, itemName: it.name, batchId: b.id, batchNo: b.batchNo, expiryMonth: b.expiryMonth, baseUnit: it.baseUnit, expected: null, counted: null, difference: null };
      });
      const c = { id: 'sc-1', locationId: l.id, locationName: l.name, status: 'OPEN', startedAt: '2027-03-10T05:00:00Z', startedName: 'Pankaj', version: 1, lines };
      counts.unshift(c);
      return route.fulfill({ status: 201, json: c });
    }
    const cm = path.match(/^\/api\/stock-counts\/([^/]+)\/(entries|submit|decide|cancel)$/);
    if (cm) {
      const c = counts.find((x) => x.id === cm[1]) as { status: string; version: number; locationId: string; lines: Record<string, unknown>[] };
      const b = req.postDataJSON();
      if (cm[2] === 'entries') for (const e of b.entries) { const l = c.lines.find((x) => x.id === e.lineId)!; l.counted = e.counted; }
      if (cm[2] === 'submit') { c.status = 'SUBMITTED'; c.version++; for (const l of c.lines) { const q = bal.get(`${c.locationId}|${l.batchId}`) ?? 0; l.expected = q; l.difference = Number(l.counted) - q; } }
      if (cm[2] === 'decide') { c.status = b.approve ? 'APPROVED' : 'REJECTED'; c.version++; }
      if (cm[2] === 'cancel') { c.status = 'CANCELLED'; c.version++; }
      return route.fulfill({ json: c });
    }
    if (path === '/api/dispense-queue') return route.fulfill({ json: [rx] });
    if (path === '/api/dispense-queue/rx-1') return route.fulfill({ json: rx });
    if (path === '/api/dispense-alerts') return route.fulfill({ json: alerts });
    if (path === '/api/dispensations' && req.method() === 'POST') {
      const b = req.postDataJSON();
      if (b.version !== rx.version) return route.fulfill({ status: 422, json: { code: 'rx-changed', status: 422 } });
      const l = b.lines[0];
      const { it, b: batch } = l.batchId ? findBatch(l.batchId)! : (() => { const k = [...bal.keys()].find((x) => x.startsWith(`${b.locationId}|`))!; return findBatch(k.split('|')[1])!; })();
      if ((bal.get(`${b.locationId}|${batch.id}`) ?? 0) < l.qty) return route.fulfill(short());
      move(b.locationId, String(batch.id), -l.qty);
      alerts.length = 0;
      return route.fulfill({ status: 201, json: { id: 'ds-1', number: 'DSP/26-27/000001', prescriptionId: 'rx-1', version: 2, patientName: rx.patientName, locationName: 'Main store',
        total: (l.qty * 7).toFixed(2), dispensedAt: '2027-03-10T05:30:00Z', dispensedName: 'Pankaj', lines: [{ lineNo: 1, rxLine: 1, itemId: it.id, itemName: it.name, schedule: 'H1',
          batchId: batch.id, batchNo: batch.batchNo, expiryMonth: batch.expiryMonth, qty: l.qty, parts: parts(it, l.qty), price: (l.qty * 7).toFixed(2) }] } });
    }
    if (path === '/api/h1-register/print') return route.fulfill({ contentType: 'text/html', body: '<!DOCTYPE html><html><body><h1>Schedule H1 register</h1></body></html>' });
    if (path === '/api/write-offs' && req.method() === 'GET') return route.fulfill({ json: writeOffs });
    if (path === '/api/write-offs') {
      const b = req.postDataJSON();
      const { it, b: batch } = findBatch(b.batchId)!;
      const w = { id: `w-${writeOffs.length + 1}`, locationId: b.locationId, locationName: 'Main store', itemId: it.id, itemName: it.name, batchId: batch.id, batchNo: batch.batchNo,
        qty: b.qty, reason: b.reason, requestedAt: '2027-03-10T05:30:00Z', requestedName: 'Pankaj', status: 'PENDING' };
      writeOffs.unshift(w);
      return route.fulfill({ status: 201, json: w });
    }
    const dec = path.match(/^\/api\/write-offs\/([^/]+)\/decide$/);
    if (dec) { const w = writeOffs.find((x) => x.id === dec[1])!; Object.assign(w, { status: req.postDataJSON().approve ? 'APPROVED' : 'REJECTED', decidedName: 'Ajay Admin' }); return route.fulfill({ json: w }); }
    const rc = path.match(/^\/api\/stock-batches\/([^/]+)\/recall$/);
    if (rc) {
      const f = findBatch(rc[1])!;
      f.b.recalled = true;
      let units = 0;
      for (const [k, q] of [...bal.entries()]) if (k.endsWith(`|${rc[1]}`) && q > 0 && !k.startsWith('l-q|')) { bal.set(k, 0); bal.set(`l-q|${rc[1]}`, (bal.get(`l-q|${rc[1]}`) ?? 0) + q); units += q; }
      if (!locations.some((l) => l.id === 'l-q')) locations.push({ id: 'l-q', facilityId: 'f', name: 'Quarantine', kind: 'QUARANTINE', active: true, version: 1 });
      return route.fulfill({ json: { batches: 1, units } });
    }
    return route.fulfill({ status: 404, json: {} });
  });
  return reg;
}
