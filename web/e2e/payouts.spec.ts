// DEV-075 doctor payouts in the browser (handbook 9az): the owner sees a month's payout lines and each doctor's total
// and closes a month that is over (EC-54: later money goes in a later month); the admin keeps the payout rules.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const OWNER = { ...RECEPTION, userId: 'omkar', roles: ['owner'], permissions: ['PATIENT_READ', 'PAYROLL_VIEW', 'PAYROLL_APPROVE', 'PAYOUT_MANAGE'] };
const ADMIN = { ...RECEPTION, userId: 'ajay', roles: ['admin'], permissions: ['PATIENT_READ', 'PAYROLL_VIEW', 'PAYOUT_MANAGE'] };
const line = (id: string, description: string, amount: string, over: Json = {}): Json => ({ id, doctorId: 'dr-1', doctorName: 'Dr Sneha Kale', billId: 'b1',
  billNumber: 'B/2728/000041', description, method: 'PERCENT', full: '180.00', amount, received: '440.00', payable: '880.00', createdAt: '2027-11-10T04:30:00Z', ...over });

async function fake(page: import('@playwright/test').Page) {
  let closed = false;
  const sent: { path: string; body: Json }[] = [];
  let rules: Json[] = [{ id: 'r1', doctorId: 'dr-1', doctorName: 'Dr Sneha Kale', chargeKind: 'CONSULTATION', method: 'PERCENT', percent: '60.00',
    effectiveFrom: '2027-11-02', note: 'Visiting physician', createdName: 'Ajay Admin', createdAt: '2027-11-02T04:30:00Z', current: true }];
  const nov = () => ({ month: '2027-11', closed, closedAt: closed ? '2027-12-03T04:30:00Z' : undefined, closedName: closed ? 'Omkar Deshmukh' : undefined,
    canClose: !closed, total: '380.00',
    doctors: [{ doctorId: 'dr-1', doctorName: 'Dr Sneha Kale', lines: 4, earned: '380.00', reversed: '0.00', net: '380.00' }],
    lines: [line('l1', 'OPD consultation', '90.00'), line('l2', 'ECG', '100.00', { method: 'FIXED', full: '200.00' }),
      line('l3', 'OPD consultation', '90.00', { received: '880.00' }), line('l4', 'ECG', '100.00', { method: 'FIXED', full: '200.00', received: '880.00' })] });
  const dec = { month: '2027-12', closed: false, canClose: false, total: '-380.00',
    doctors: [{ doctorId: 'dr-1', doctorName: 'Dr Sneha Kale', lines: 2, earned: '0.00', reversed: '380.00', net: '-380.00' }],
    lines: [line('l5', 'OPD consultation', '-180.00', { received: '0.00' }), line('l6', 'ECG', '-200.00', { method: 'FIXED', full: '200.00', received: '0.00' })] };
  await page.route('**/api/payouts/months', (r) => r.fulfill({ json: [{ month: '2027-12', closed: false, total: '-380.00' },
    { month: '2027-11', closed, total: '380.00', closedName: closed ? 'Omkar Deshmukh' : undefined }, { month: '2027-10', closed: true, total: '0.00' }] }));
  await page.route(/\/api\/payouts\/months\/2027-1[12](\/close)?$/, (r) => {
    const path = new URL(r.request().url()).pathname;
    if (path.endsWith('/close')) { sent.push({ path, body: r.request().postDataJSON() as Json }); closed = true; return r.fulfill({ json: nov() }); }
    return r.fulfill({ json: path.endsWith('2027-11') ? nov() : dec });
  });
  await page.route('**/api/payout-rules', (r) => {
    if (r.request().method() === 'POST') {
      const body = r.request().postDataJSON() as Json; sent.push({ path: '/api/payout-rules', body });
      if (body.method === 'FIXED' && body.amount === '120') return r.fulfill({ status: 422, json: { code: 'rule-exists', title: 'x', status: 422 } });
      rules = [...rules, { id: `r${rules.length + 1}`, ...body, doctorName: 'Dr Sneha Kale', chargeItemName: 'ECG', amount: '100.00', createdName: 'Ajay Admin',
        createdAt: '2027-12-03T04:30:00Z', current: false }];
    }
    return r.fulfill({ json: rules });
  });
  await page.route('**/api/doctors*', (r) => r.fulfill({ json: [{ id: 'dr-1', fullName: 'Dr Sneha Kale', specialty: 'Medicine', active: true, slotMinutes: 10, version: 0 }] }));
  await page.route('**/api/charge-items*', (r) => r.fulfill({ json: [{ id: 'c-ecg', code: 'PROC-ECG', name: 'ECG', kind: 'PROCEDURE', price: '250.00',
    taxCategory: 'EXEMPT', active: true, version: 1 }] }));
  return sent;
}

test('the owner reads a month by doctor and closes it; a refund after shows in the next month (EC-54)', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-12-03T06:00:00Z'));
  await fakeKeycloak(page, OWNER);
  const sent = await fake(page);
  await page.goto('/payouts');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const months = page.getByRole('region', { name: "Doctors' payouts by month" });
  await expect(months.getByLabel('Month')).toHaveValue('2027-12');
  await expect(months.getByRole('table', { name: 'Totals by doctor' }).getByRole('row').nth(1)).toHaveText('Dr Sneha Kale2₹0.00₹380.00₹-380.00');
  await expect(months.getByRole('button', { name: /^Close/ })).toHaveCount(0);   // December is not over
  await months.getByLabel('Month').selectOption('2027-11');
  await expect(months.getByRole('table', { name: 'Payout lines' }).getByRole('row').nth(1))
    .toHaveText('Dr Sneha KaleB/2728/000041OPD consultation₹180.00₹440.00 of ₹880.00₹90.002027-11-10');
  await expectAccessible(page, 'payout month');
  await months.getByRole('button', { name: 'Close November 2027 at ₹380.00' }).click();
  await expect(months.getByRole('status')).toHaveText('November 2027 is closed. Later changes go in a later month.');
  expect(sent[0]).toEqual({ path: '/api/payouts/months/2027-11/close', body: { total: '380.00' } });
  await expect(months).toContainText('Closed by Omkar Deshmukh on 2027-12-03');
  await expect(months.getByRole('button', { name: /^Close/ })).toHaveCount(0);
  await months.getByLabel('Month').selectOption('2027-12');
  await expect(months.getByRole('table', { name: 'Payout lines' })).toContainText('₹-180.00');
});

test('the admin adds payout rules; a clash is refused', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2027-12-03T06:00:00Z'));
  await fakeKeycloak(page, ADMIN);
  const sent = await fake(page);
  await page.goto('/payouts');
  await page.getByRole('button', { name: 'Sign in' }).click();
  const rules = page.getByRole('region', { name: 'Payout rules' });
  await expect(rules.getByRole('list', { name: 'Payout rules' })).toContainText('Dr Sneha Kale · Consultations · 60% of the line · from 2027-11-02 In force — Visiting physician · Ajay Admin');
  const form = rules.getByRole('form', { name: 'Add the rule' });
  await form.getByLabel('Doctor', { exact: true }).selectOption({ label: 'Dr Sneha Kale' });
  await form.getByLabel('For').selectOption({ label: 'ECG' });
  await form.getByLabel('How the doctor earns').selectOption({ label: 'A fixed amount a unit' });
  await form.getByRole('button', { name: 'Add the rule' }).click();
  await expect(rules.getByRole('alert')).toHaveText('Give the amount in rupees, like 250.');
  await form.getByLabel('Rupees a unit').fill('120');
  await form.getByRole('button', { name: 'Add the rule' }).click();
  await expect(rules.getByRole('alert')).toHaveText('There is already a rule for this doctor and charge starting that day.');
  await form.getByLabel('Rupees a unit').fill('100');
  await form.getByLabel('Starts on').fill('2027-12-10');
  await form.getByRole('button', { name: 'Add the rule' }).click();
  await expect(rules.getByRole('status')).toHaveText('The rule is saved.');
  expect(sent.at(-1)!.body).toEqual({ doctorId: 'dr-1', chargeItemId: 'c-ecg', method: 'FIXED', amount: '100', effectiveFrom: '2027-12-10' });
  await expect(rules.getByRole('list', { name: 'Payout rules' })).toContainText('Dr Sneha Kale · ECG · ₹100.00 a unit · from 2027-12-10 Starts later');
  await expectAccessible(page, 'payout rules');
});
