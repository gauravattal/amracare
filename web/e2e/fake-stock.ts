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
    if (path === '/api/stock/balances') {
      const loc = url.searchParams.get('locationId');
      const rows = [...bal.entries()].filter(([k, q]) => k.startsWith(`${loc}|`) && q > 0).map(([k, q]) => {
        const { it, b } = findBatch(k.split('|')[1])!;
        const l = locations.find((x) => x.id === loc)!;
        return { locationId: loc, locationName: l.name, itemId: it.id, itemName: it.name, baseUnit: it.baseUnit, batchId: b.id, batchNo: b.batchNo,
          expiryDate: b.expiryDate, expired: false, qty: q, parts: parts(it, q), mrp: b.mrp, mrpPackName: b.mrpPackName, unitPrice: b.unitPrice };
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
  return reg;
}
