// DEV-053 the in-patient chart: the banner says who this is (EC-22), the nurse scans the wristband before a dose and
// another patient's wristband is refused by name; a doctor orders a medicine; vitals since admission are charted.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { DOCTOR, fakeKeycloak, NURSE } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });

const stay = { id: 's1', bedId: 'bed-B3', bedCode: 'B3', wardName: 'Male ward', bedClassName: 'General', dailyRate: '1500.00', startedAt: '2027-03-08T03:35:00Z' };
const admission = { id: 'a1', number: 'IP/2627/000006', patientId: 'p-4', patientName: 'Sunanda Wankhede', patientMrn: 'SSH1/2627/000014', patientSex: 'FEMALE', patientAge: 52,
  doctorId: 'd1', doctorName: 'Dr. Asha Kale', reason: 'Pneumonia', admittedAt: '2027-03-08T03:35:00Z', status: 'ADMITTED', version: 1, currentStay: stay, stays: [stay] };

function round(doseGiven: boolean, extra: Record<string, unknown>[] = []) {
  return { admissionId: 'a1', admissionNumber: 'IP/2627/000006', patientName: 'Sunanda Wankhede', patientMrn: 'SSH1/2627/000014', patientSex: 'FEMALE', patientAge: 52,
    bedCode: 'B3', wardName: 'Male ward', wristbandCode: 'AMRW1:IP/2627/000006', day: '2027-03-08', orders: [
      { id: 'o1', drug: 'Ceftriaxone 1 g injection', dose: '1 g', route: 'IV', frequency: 'BD', startsAt: '2027-03-08T02:30:00Z', orderedAt: '2027-03-08T02:30:00Z', orderedBy: 'deepak',
        asNeeded: [], slots: [
          { at: '2027-03-08T02:30:00Z', state: doseGiven ? 'RECORDED' : 'OVERDUE', dose: doseGiven ? { id: 'x', slotAt: '2027-03-08T02:30:00Z', status: 'GIVEN', recordedAt: '2027-03-08T04:00:00Z', recordedBy: 'nisha', wristbandScanned: true } : undefined },
          { at: '2027-03-08T14:30:00Z', state: 'UPCOMING' }] },
      ...extra] };
}

async function fakeChart(page: Page) {
  const posts: { path: string; body: unknown }[] = [];
  let given = false, extra: Record<string, unknown>[] = [];
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-03-08', counts: { free: 0, occupied: 1, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions(\?.*)?$/, (r) => r.fulfill({ json: [admission] }));
  await page.route(/\/api\/patients\/p-4\/vitals/, (r) => r.fulfill({ json: [
    { id: 'v1', patientId: 'p-4', facilityId: 'f', recordedAt: '2027-03-08T04:00:00Z', recordedBy: 'nisha', temperatureC: 39.1, pulse: 112, ageEstimated: false, assessment: [], worstLevel: 'HIGH' },
    { id: 'v2', patientId: 'p-4', facilityId: 'f', recordedAt: '2027-03-08T08:00:00Z', recordedBy: 'nisha', temperatureC: 38.2, pulse: 98, ageEstimated: false, assessment: [], worstLevel: 'HIGH' }] }));
  await page.route(/\/api\/admissions\/a1\/charges$/, (r) => r.fulfill({ json: { admissionId: 'a1', admissionNumber: 'IP/2627/000006', patientName: 'Sunanda Wankhede', lines: [], total: '0.00' } }));
  await page.route(/\/api\/stock-locations/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions\/a1\/medicines(\/.*)?(\?.*)?$/, async (r) => {
    const req = r.request(), path = new URL(req.url()).pathname;
    if (req.method() === 'GET') return r.fulfill({ json: round(given, extra) });
    const body = req.postDataJSON() as Record<string, string>;
    posts.push({ path, body });
    if (path.endsWith('/doses')) {
      if (body.wristbandCode === 'AMRW1:IP/2627/000002') return r.fulfill({ status: 422, json: { status: 422, code: 'wristband-mismatch',
        detail: "This wristband is Ravi Thakre (IP/2627/000002)'s, not Sunanda Wankhede's. Do not give the medicine; check the patient." } });
      given = true;
      return r.fulfill({ json: round(true) });
    }
    extra = [{ id: 'o2', drug: body.drug, dose: body.dose, route: body.route, frequency: body.frequency, startsAt: '2027-03-08T05:00:00Z', orderedAt: '2027-03-08T05:00:00Z', orderedBy: 'deepak', asNeeded: [], slots: [] }];
    return r.fulfill({ json: round(given, extra) });
  });
  return posts;
}

test('the nurse scans the wristband: another patient\'s is refused by name, the right one records the dose', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nisha Pawar');
  const posts = await fakeChart(page);
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  const banner = page.getByRole('region', { name: 'Patient' });
  await expect(banner.getByRole('heading', { name: 'Sunanda Wankhede' })).toBeVisible();
  await expect(banner).toContainText('52 yrs · Female · UHID SSH1/2627/000014 · IP/2627/000006');
  await expect(banner).toContainText('Male ward · Bed B3');
  await expect(page.getByRole('img', { name: 'Pulse: 112, 98' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Medicine round' })).toContainText('Ceftriaxone 1 g injection · 1 g · IV · twice a day (08, 20)');
  await expectAccessible(page, 'chart');

  const slots = page.getByRole('list', { name: 'Dose times for Ceftriaxone 1 g injection' });
  await expect(slots.getByRole('listitem')).toHaveText(['08:00 · overdue', '20:00 · later']);
  await slots.getByRole('button', { name: '08:00 · overdue' }).click();
  const form = page.getByRole('form', { name: 'Ceftriaxone 1 g injection at 08:00 for Sunanda Wankhede' });
  const scan = form.getByLabel("Scan the patient's wristband");
  await expect(scan).toBeFocused();
  await scan.fill('AMRW1:IP/2627/000002');
  await scan.press('Enter');
  await expect(form.getByRole('alert')).toHaveText("This wristband is Ravi Thakre (IP/2627/000002)'s, not Sunanda Wankhede's. Do not give the medicine; check the patient.");
  await expect(scan).toHaveValue('');
  await scan.fill('AMRW1:IP/2627/000006');
  await scan.press('Enter');
  await expect(page.getByRole('region', { name: 'Medicine round' }).getByRole('status')).toHaveText('Ceftriaxone 1 g injection 08:00 recorded.');
  await expect(slots.getByRole('listitem').first()).toHaveText('08:00 · given ✓');
  expect(posts.map((p) => p.body)).toEqual([
    { slotAt: '2027-03-08T02:30:00Z', status: 'GIVEN', wristbandCode: 'AMRW1:IP/2627/000002' },
    { slotAt: '2027-03-08T02:30:00Z', status: 'GIVEN', wristbandCode: 'AMRW1:IP/2627/000006' },
  ]);
  await expect(page.getByRole('form', { name: 'Order a medicine' })).toHaveCount(0);   // nurses do not order
});

test('a doctor orders a medicine; doctors do not record doses', async ({ page }) => {
  await fakeKeycloak(page, DOCTOR, 'Dr. Deepak Joshi');
  const posts = await fakeChart(page);
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  await expect(page.getByRole('button', { name: /08:00/ })).toHaveCount(0);
  const order = page.getByRole('form', { name: 'Order a medicine' });
  await order.getByLabel('Medicine and strength').fill('Paracetamol 500 mg tablet');
  await order.getByLabel('Dose').fill('1 tablet');
  await order.getByLabel('How often').selectOption('TDS');
  await order.getByRole('button', { name: 'Order' }).click();
  await expect(page.getByRole('region', { name: 'Medicine round' }).getByRole('status')).toHaveText('Paracetamol 500 mg tablet ordered.');
  expect(posts[0].body).toEqual({ drug: 'Paracetamol 500 mg tablet', dose: '1 tablet', route: 'ORAL', frequency: 'TDS' });
  await expectAccessible(page, 'order medicine');
});

test('the nurse scans a consumable: stock and the patient\'s charges change together, and a mistake is undone', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nisha Pawar');
  await fakeChart(page);
  const line = (id: string, group: string, p: Record<string, unknown>) => ({ id, groupId: group, kind: 'CONSUMABLE', description: 'Gloves (pair)', gstRate: '12',
    chargedAt: '2027-03-08T04:30:00Z', chargedBy: 'Nisha Pawar', canUndo: true, location: 'Ward 2 store', ...p });
  let lines: Record<string, unknown>[] = [];
  const posts: { path: string; body: unknown }[] = [];
  const charges = () => ({ admissionId: 'a1', admissionNumber: 'IP/2627/000006', patientName: 'Sunanda Wankhede', lines,
    total: (lines.reduce((t, l) => t + Math.round(Number(l.amount) * 100), 0) / 100).toFixed(2) });
  await page.route(/\/api\/stock-locations/, (r) => r.fulfill({ json: [
    { id: 'st', name: 'Main store', kind: 'STORE', active: true, facilityId: 'f', version: 1 }, { id: 'w2', name: 'Ward 2 store', kind: 'WARD', active: true, facilityId: 'f', version: 1 }] }));
  await page.route(/\/api\/admissions\/a1\/charges$/, (r) => r.fulfill({ json: charges() }));
  await page.route(/\/api\/admissions\/a1\/consumables(\/.*)?$/, (r) => {
    const path = new URL(r.request().url()).pathname, body = r.request().postDataJSON() as Record<string, unknown>;
    posts.push({ path, body });
    if (path.endsWith('/undo')) {
      lines = [...lines.map((l) => l.groupId === 'g1' ? { ...l, reversed: true, canUndo: false } : l),
        line('r1', 'g9', { qtyUnits: -3, amount: '-15.00', batchNo: 'B1', reverses: 'c1', reason: body.reason, canUndo: false, chargedAt: '2027-03-08T05:00:00Z' }),
        line('r2', 'g9', { qtyUnits: -2, amount: '-12.00', batchNo: 'B2', reverses: 'c2', reason: body.reason, canUndo: false, chargedAt: '2027-03-08T05:00:00Z' })];
      return r.fulfill({ json: charges() });
    }
    if (body.qty === 50) return r.fulfill({ status: 422, json: { status: 422, code: 'stock-insufficient', detail: 'Only 8 left here. Choose another batch or a smaller quantity.' } });
    lines = [line('c1', 'g1', { qtyUnits: 3, amount: '15.00', batchNo: 'B1' }), line('c2', 'g1', { qtyUnits: 2, amount: '12.00', batchNo: 'B2' })];
    return r.fulfill({ json: charges() });
  });
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  const panel = page.getByRole('region', { name: 'Consumables used' });
  await expect(panel).toContainText('Nothing used yet.');
  const form = panel.getByRole('form', { name: 'Consumables for Sunanda Wankhede' });
  await expect(form.getByLabel('Take from')).toHaveValue('w2');                 // the ward store comes first
  await form.getByLabel('Scan the barcode').fill('8907123456');
  await form.getByLabel('How many packs').fill('5');
  await form.getByLabel('Scan the barcode').press('Enter');
  await expect(panel.getByRole('status')).toHaveText('Gloves (pair) added: ₹27.00.');
  const used = panel.getByRole('list', { name: 'Consumables charged' });
  await expect(used.getByRole('listitem', { name: 'Gloves (pair)' })).toContainText('5 units · ₹27.00');
  await expect(used.getByRole('listitem', { name: 'Gloves (pair)' })).toContainText('batch B1, B2');
  await expect(panel).toContainText('Consumables total ₹27.00');
  await expect(form.getByLabel('Scan the barcode')).toBeFocused();
  await expectAccessible(page, 'consumables');

  // a box is more than the ward has: the server's sentence, and nothing changes
  await form.getByLabel('Scan the barcode').fill('8908123456');
  await form.getByLabel('How many packs').fill('50');
  await form.getByRole('button', { name: 'Add to patient' }).click();
  await expect(panel.getByRole('alert')).toHaveText('Only 8 left here. Choose another batch or a smaller quantity.');
  await expect(panel).toContainText('Consumables total ₹27.00');

  // scanned for the wrong patient: undone with a reason
  await used.getByRole('button', { name: 'Undo Gloves (pair)' }).click();
  const undo = used.getByRole('form', { name: 'Undo Gloves (pair)' });
  await undo.getByRole('button', { name: 'Undo and put back' }).click();
  await expect(undo.getByRole('alert')).toHaveText('Say why, in a few words.');
  await undo.getByLabel('Why undo it?').fill('Scanned for the wrong bed');
  await undo.getByRole('button', { name: 'Undo and put back' }).click();
  await expect(panel.getByRole('status')).toHaveText('Gloves (pair) undone; the stock is back.');
  await expect(used.getByRole('listitem', { name: 'Undo of Gloves (pair)' })).toContainText('Scanned for the wrong bed');
  await expect(panel).toContainText('Consumables total ₹0.00');
  await expect(used.getByRole('button', { name: /Undo/ })).toHaveCount(0);
  expect(posts.map((p) => p.body)).toEqual([
    { locationId: 'w2', barcode: '8907123456', qty: 5 }, { locationId: 'w2', barcode: '8908123456', qty: 50 }, { reason: 'Scanned for the wrong bed' }]);
});

test('the chart shows the bed days charged so far and every in-patient charge together (DEV-056)', async ({ page }) => {
  await fakeKeycloak(page, NURSE, 'Nisha Pawar');
  await fakeChart(page);
  const bed = (id: string, n: number, p: Record<string, unknown>) => ({ id, groupId: `g${id}`, kind: 'BED', gstRate: '0', chargedAt: '2027-03-08T03:35:00Z', chargedBy: 'Bed charges',
    qtyUnits: 1, bedDay: n, canUndo: false, ...p });
  await page.route(/\/api\/admissions\/a1\/charges$/, (r) => r.fulfill({ json: { admissionId: 'a1', admissionNumber: 'IP/2627/000006', patientName: 'Sunanda Wankhede', total: '7527.00', lines: [
    bed('b1', 1, { description: 'Bed day 1 (8 Mar 2027) · General · bed B3', amount: '1500.00' }),
    bed('b2', 2, { description: 'Bed day 2 (9 Mar 2027) · General · bed B3', amount: '1500.00', reversed: true }),
    bed('r2', 2, { description: 'Bed day 2 (9 Mar 2027) · General · bed B3', amount: '-1500.00', qtyUnits: -1, reverses: 'b2', reason: 'Bed changed: day 2 is now ICU' }),
    bed('b3', 2, { description: 'Bed day 2 (9 Mar 2027) · ICU · bed I1', amount: '6000.00' }),
    { id: 'c1', groupId: 'gc', kind: 'CONSUMABLE', description: 'Gloves (pair)', amount: '27.00', gstRate: '12', chargedAt: '2027-03-08T04:30:00Z', chargedBy: 'Nisha Pawar', qtyUnits: 5, canUndo: true },
  ] } }));
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Open chart for Sunanda Wankhede' }).click();
  const panel = page.getByRole('region', { name: 'Bed days charged' });
  await expect(panel.getByRole('listitem')).toHaveText(['Bed day 1 (8 Mar 2027) · General · bed B3 · ₹1500.00', 'Bed day 2 (9 Mar 2027) · ICU · bed I1 · ₹6000.00']);
  await expect(panel).toContainText('All in-patient charges so far ₹7527.00');
  await expect(page.getByRole('region', { name: 'Consumables used' })).toContainText('Consumables total ₹27.00');
  await expect(page.getByRole('region', { name: 'Consumables used' }).getByRole('listitem')).toHaveCount(1);
  await expectAccessible(page, 'bed days');
});
