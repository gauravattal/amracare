// A pretend item master for the DEV-034 browser tests; conversions follow the same rules as PackMath (tested in the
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
  const locations = [{ id: 'l-1', facilityId: 'f', name: 'Main store', kind: 'STORE', active: true, version: 1 }];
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
