// DEV-058 packages in the browser (EC-41): the desk puts a package on a stay and sees what lies outside it as the
// patient's; the owner absorbs a line; an admin sets up a package in Settings.
import { expect, test, type Page } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
const stay = { id: 's1', bedId: 'bed-P1', bedCode: 'P1', wardName: 'Surgical ward', bedClassName: 'General', dailyRate: '1500.00', startedAt: '2027-08-02T03:30:00Z' };
const admission = { id: 'a1', number: 'IP/2627/000012', patientId: 'p-12', patientName: 'Vinod Thakare', patientMrn: 'SSH1/2627/000040', patientSex: 'MALE', patientAge: 34,
  doctorId: 'd1', doctorName: 'Dr. Asha Kale', reason: 'Appendicitis', admittedAt: '2027-08-02T03:30:00Z', status: 'ADMITTED', version: 1, currentStay: stay, stays: [stay] };
const base = { admissionId: 'a1', admissionNumber: 'IP/2627/000012', patientId: 'p-12', patientName: 'Vinod Thakare', wardName: 'Surgical ward', bedCode: 'P1',
  admittedAt: '2027-08-02T03:30:00Z', bedDays: 4, bedCharges: '6000.00', consumables: '180.00', held: '25000.00', low: false, noDeposit: false, lowLevel: '5000.00',
  asOf: '2027-08-05T03:00:00Z', deposits: [] };
const day4 = { chargeId: 'c4', description: 'Bed day 4 (5 Aug 2027) · General · bed P1', amount: '1500.00', outside: '1500.00', absorbed: false };
const dressing = { chargeId: 'c9', description: 'Dressing', amount: '150.00', outside: '60.00', absorbed: false };
const pkg = (lines: Record<string, unknown>[], outside: string, absorbed: string) => ({ packageId: 'pk1', code: 'APX', name: 'Appendectomy', price: '20000.00', bedDays: 3,
  consumableAllowance: '100.00', covered: '4620.00', outside, absorbed, lines, appliedAt: '2027-08-02T04:00:00Z', appliedBy: 'Rita Patil' });

async function open(page: Page, user: typeof RECEPTION, first: Record<string, unknown>) {
  let bill = first;
  const sent: { path: string; body: unknown }[] = [];
  await fakeKeycloak(page, user, 'Omkar Deshmukh');
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-08-05', counts: { free: 0, occupied: 1, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions(\?.*)?$/, (r) => r.fulfill({ json: [admission] }));
  await page.route('**/api/ipd/low-deposits', (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions\/a1\/family-links/, (r) => r.fulfill({ json: [] }));
  await page.route('**/api/ipd-packages', (r) => r.fulfill({ json: [{ id: 'pk1', code: 'APX', name: 'Appendectomy', price: '20000.00', taxCategory: 'EXEMPT', bedDays: 3, bedClassIds: [],
    bedClassNames: [], consumableAllowance: '100.00', items: [], active: true, version: 1 }] }));
  await page.route('**/api/admissions/a1/running-bill', (r) => r.fulfill({ json: bill }));
  await page.route(/\/api\/admissions\/a1\/(package|charges\/c4\/absorb)$/, (r) => {
    const path = new URL(r.request().url()).pathname, body = r.request().postDataJSON();
    sent.push({ path, body });
    bill = path.endsWith('/absorb')
      ? { ...base, total: '20060.00', left: '4940.00', toPay: '0.00', stayPackage: pkg([{ ...day4, absorbed: true, absorbedReason: body.reason, absorbedBy: 'Omkar Deshmukh' }, dressing], '60.00', '1500.00') }
      : { ...base, total: '21560.00', left: '3440.00', toPay: '0.00', stayPackage: pkg([day4, dressing], '1560.00', '0.00') };
    return r.fulfill({ json: bill });
  });
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Bill so far for Vinod Thakare' }).click();
  return sent;
}

test('the desk puts a package on the stay; what lies outside it is the patient’s', async ({ page }) => {
  const sent = await open(page, { ...RECEPTION, permissions: [...RECEPTION.permissions, 'BILL_CREATE'] }, { ...base, total: '6180.00', left: '18820.00', toPay: '0.00' });
  const section = page.getByRole('region', { name: 'Package' });
  await section.getByLabel('Choose a package').selectOption({ label: 'Appendectomy · ₹20000.00' });
  await section.getByRole('button', { name: 'Put it on the stay' }).click();
  await expect(section.getByRole('status')).toHaveText('Package put on the stay.');
  expect(sent[0].body).toEqual({ packageId: 'pk1' });
  await expect(page.getByRole('list', { name: 'Charges outside the package' }).getByRole('listitem')).toHaveText([
    'Bed day 4 (5 Aug 2027) · General · bed P1 · ₹1500.00 · the patient pays', 'Dressing · ₹60.00 · the patient pays']);
  await expect(page.getByRole('definition').first()).toHaveText('₹20000.00');
  await expect(page.getByRole('term').first()).toHaveText('Package: Appendectomy');
  await expect(page.getByRole('list', { name: 'Charges outside the package' })).not.toContainText('Absorb');   // the desk does not absorb
  await expectAccessible(page, 'package on the bill');
});

test('the owner approves that the hospital bears a line outside the package', async ({ page }) => {
  const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE', 'PACKAGE_ABSORB', 'BILL_DISCOUNT'] };
  const sent = await open(page, OWNER, { ...base, total: '21560.00', left: '3440.00', toPay: '0.00', stayPackage: pkg([day4, dressing], '1560.00', '0.00') });
  const list = page.getByRole('list', { name: 'Charges outside the package' });
  await list.getByRole('button', { name: 'Absorb Bed day 4 (5 Aug 2027) · General · bed P1' }).click();
  const form = list.getByRole('form', { name: /^Absorb Bed day 4/ });
  await form.getByRole('button', { name: 'Approve: the hospital bears it' }).click();
  await expect(form.getByRole('alert')).toHaveText('Say why, in a few words.');
  await form.getByLabel('Why does the hospital bear it?').fill('Surgeon’s delay');
  await form.getByRole('button', { name: 'Approve: the hospital bears it' }).click();
  await expect(page.getByRole('region', { name: 'Package' }).getByRole('status')).toContainText('the hospital bears it');
  await expect(list.getByRole('listitem').first()).toHaveText('Bed day 4 (5 Aug 2027) · General · bed P1 · ₹1500.00 · borne by the hospital (Omkar Deshmukh: Surgeon’s delay)');
  expect(sent).toEqual([{ path: '/api/admissions/a1/charges/c4/absorb', body: { reason: 'Surgeon’s delay' } }]);
  await expectAccessible(page, 'absorb');
});

test('an admin sets up a package in Settings', async ({ page }) => {
  const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'SETTINGS_MANAGE'] };
  await fakeKeycloak(page, ADMIN);
  await page.route('**/api/settings/notifications', (r) => r.fulfill({ json: { fallback: 'NONE' } }));
  await page.route('**/api/bed-classes', (r) => r.fulfill({ json: [{ id: 'gc', name: 'General', chargeItemId: 'ci', chargeName: 'General bed', dailyRate: '1500.00', active: true, version: 1 },
    { id: 'ic', name: 'ICU', chargeItemId: 'ci2', chargeName: 'ICU bed', dailyRate: '6000.00', active: true, version: 1 }] }));
  await page.route(/\/api\/stock-items\?/, (r) => r.fulfill({ json: [{ id: 'gl', name: 'Gloves (pair)', kind: 'CONSUMABLE', baseUnit: 'PAIR', active: true, version: 1, packs: [], batches: [] }] }));
  let saved: Record<string, unknown>[] = [];
  const sent: unknown[] = [];
  await page.route('**/api/ipd-packages', (r) => {
    if (r.request().method() === 'PUT') {
      const b = r.request().postDataJSON(); sent.push(b);
      saved = [{ id: 'pk1', ...b, price: '20000.00', consumableAllowance: '100.00', bedClassNames: ['General'], items: [{ itemId: 'gl', units: 4, itemName: 'Gloves (pair)' }], active: true, version: 1 }];
      return r.fulfill({ json: saved[0] });
    }
    return r.fulfill({ json: saved });
  });
  await page.goto('/settings');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const section = page.getByRole('region', { name: 'In-patient packages' });
  await expect(section).toContainText('No packages yet.');
  const form = section.getByRole('form', { name: 'New package' });
  await form.getByLabel('Code', { exact: true }).fill('apx');
  await form.getByLabel('Name').fill('Appendectomy');
  await form.getByLabel('Price (₹)').fill('20000');
  await form.getByLabel('Bed days included').fill('three');
  await form.getByRole('button', { name: 'Save the package' }).click();
  await expect(section.getByRole('alert')).toHaveText('Check the code (capitals and digits), name, price, days, SAC code and units.');
  await form.getByLabel('Bed days included').fill('3');
  await form.getByLabel('Other consumables up to (₹)').fill('100');
  await form.getByRole('checkbox', { name: 'General' }).check();
  await form.getByLabel('Add an item').fill('glo');
  await form.getByRole('button', { name: 'Choose Gloves (pair)' }).click();
  await form.getByLabel('Units of Gloves (pair)').fill('4');
  await form.getByRole('button', { name: 'Save the package' }).click();
  await expect(section.getByRole('status')).toHaveText('Appendectomy saved. Stays that have it keep their terms.');
  expect(sent).toEqual([{ code: 'APX', name: 'Appendectomy', price: '20000', taxCategory: 'EXEMPT', bedDays: 3, bedClassIds: ['gc'], consumableAllowance: '100', items: [{ itemId: 'gl', units: 4 }] }]);
  await expect(section.getByRole('list', { name: 'In-patient packages' })).toContainText('Appendectomy (APX) · ₹20000.00 · 3 bed days, ₹100.00 of consumables · General · Gloves (pair) ×4');
  await expectAccessible(page, 'package setup');
});
