// DEV-060 the final bill in the browser: after discharge the desk makes the stay's final bill, marks a line the
// insurer does not pay, sees the payer's share capped at the approved pre-authorisation, and finalises with that split.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
const BILLING = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'PAYMENT_COLLECT', 'BILL_DISCOUNT', 'CLAIM_MANAGE'] };
const line = (id: string, description: string, qty: number, unit: string, amount: string, source: string, patientOnly = false) => ({
  id, lineNo: 1, source, description, qty, unitPrice: unit, discount: '0.00', amount, taxRate: '0', taxable: amount, cgst: '0.00', sgst: '0.00', patientOnly });
const bill = (lines: ReturnType<typeof line>[], extra: Record<string, unknown> = {}) => ({
  id: 'b1', patientId: 'p-30', patientName: 'Lata Raut', status: 'DRAFT', lines, taxSummary: [], total: '4850.00', roundOff: '0.00', payable: '4850.00',
  createdAt: '2027-10-03T05:00:00Z', createdName: 'Bina Bhagat', version: 2, admissionId: 'a1', ...extra });
const payer = { payerId: 'py1', name: 'Star Health', policyNumber: 'P/2027/1', approved: '4000.00', reference: 'AL-2' };
const base = { admissionId: 'a1', admissionNumber: 'IP/2627/000030', patientName: 'Lata Raut', discharged: true, payer, preauthWaiting: false, preauthRejected: false,
  total: '4850.00', depositHeld: '5000.00', patientDue: '0.00' };
const bed = line('l1', 'Bed charges · General (per day)', 3, '1500.00', '4500.00', 'IPD');

test('the desk makes the final bill and finalises the split the pre-authorisation allows', async ({ page }) => {
  await fakeKeycloak(page, BILLING, 'Bina Bhagat');
  const sent: { path: string; body: unknown }[] = [];
  let fb: Record<string, unknown> = { ...base, total: '0.00', payerShare: '0.00', patientShare: '0.00', depositLeft: '5000.00' };
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-10-03', counts: { free: 1, occupied: 0, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions(\?.*)?$/, (r) => r.fulfill({ json: [] }));
  await page.route('**/api/ipd/low-deposits', (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/charge-items(\?.*)?$/, (r) => r.fulfill({ json: [] }));
  await page.route('**/api/payers', (r) => r.fulfill({ json: [{ id: 'py1', name: 'Star Health', kind: 'INSURER', active: true }] }));
  await page.route('**/api/final-bills/waiting', (r) => r.fulfill({ json: [{ admissionId: 'a1', admissionNumber: 'IP/2627/000030', patientId: 'p-30', patientName: 'Lata Raut',
    dischargedAt: '2027-10-03T04:30:00Z', bill: 'NONE' }] }));
  await page.route('**/api/admissions/a1/preauth', (r) => r.fulfill({ json: { id: 'pa1', admissionId: 'a1', payer: { id: 'py1', name: 'Star Health', kind: 'INSURER', active: true },
    policyNumber: 'P/2027/1', approved: '4000.00', createdAt: '2027-10-01T04:00:00Z', createdBy: 'Bina Bhagat', decisions: [
      { id: 'd1', seq: 1, status: 'APPROVED', approved: '3000.00', reference: 'AL-1', recordedAt: '2027-10-01T06:00:00Z', recordedBy: 'Bina Bhagat' },
      { id: 'd2', seq: 2, status: 'APPROVED', approved: '4000.00', reference: 'AL-2', note: 'Enhancement', recordedAt: '2027-10-02T06:00:00Z', recordedBy: 'Bina Bhagat' }],
    status: 'APPROVED', requested: '4000.00', missingRequired: 0, documents: [{ id: 'doc1', name: 'Cost estimate', required: true, received: true, receivedBy: 'Bina Bhagat' }],
    requests: [{ id: 'r1', seq: 1, kind: 'INITIAL', requested: '5000.00', submittedAt: '2027-10-01T05:00:00Z', submittedBy: 'Bina Bhagat', answered: true },
      { id: 'r2', seq: 2, kind: 'ENHANCEMENT', requested: '4000.00', submittedAt: '2027-10-02T05:00:00Z', submittedBy: 'Bina Bhagat', answered: true }] } }));
  await page.route(/\/api\/admissions\/a1\/final-bill(\/.*)?$/, (r) => {
    const path = new URL(r.request().url()).pathname;
    if (r.request().method() === 'POST') {
      const body = r.request().postDataJSON(); sent.push({ path, body });
      if (path.endsWith('/final-bill')) fb = { ...base, bill: bill([bed, line('l2', 'Diet', 1, '350.00', '350.00', 'CHARGE')]), payerShare: '4000.00', patientShare: '850.00', depositLeft: '4150.00' };
      else if (path.endsWith('/patient-only')) fb = { ...fb, bill: bill([bed, line('l2', 'Diet', 1, '350.00', '350.00', 'CHARGE', true)], { version: 3 }) };
      else fb = { ...fb, bill: bill([bed, line('l2', 'Diet', 1, '350.00', '350.00', 'CHARGE', true)], { status: 'FINAL', number: 'B/2627/000101', version: 4,
        payerShare: { payerId: 'py1', payerName: 'Star Health', approved: '4000.00', patientOnly: '350.00', amount: '4000.00', patientShare: '850.00' } }) };
    }
    return r.fulfill({ json: fb });
  });
  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Waiting for the final bill (1)' })).toBeVisible();
  await page.getByRole('button', { name: 'Final bill: Lata Raut' }).click();
  await expect(page.getByRole('heading', { name: 'Final bill: Lata Raut' })).toBeVisible();
  await page.getByRole('button', { name: 'Make the final bill' }).click();
  const split = page.getByRole('definition').filter({ hasText: '₹4000.00' }).first();
  await expect(split).toBeVisible();
  await expect(page.getByLabel('Who pays')).toContainText('Star Health pays');
  await expect(page.getByLabel('Who pays')).toContainText('₹850.00');
  await expect(page.getByRole('list', { name: 'The payer\'s answers' }).getByRole('listitem')).toHaveCount(4);   // two requests, two answers
  await page.getByRole('checkbox', { name: 'The payer does not pay: Diet' }).click();   // checked once the server answers
  await expect(page.getByRole('checkbox', { name: 'The payer does not pay: Diet' })).toBeChecked();
  await expectAccessible(page, 'final bill');
  await page.getByRole('button', { name: 'Finalise the final bill' }).click();
  await expect(page.getByRole('status').filter({ hasText: 'finalised' })).toHaveText('The final bill is finalised. The deposits were used for the patient\'s share.');
  await expect(page.getByRole('heading', { name: 'Bill B/2627/000101' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Finalise the final bill' })).toHaveCount(0);
  await expect(page.getByRole('form', { name: 'Record the payer\'s answer' })).toHaveCount(0);   // finalised: later answers go to the claim
  expect(sent.map((s) => s.path.replace('/api/admissions/a1', ''))).toEqual(['/final-bill', '/final-bill/lines/l2/patient-only', '/final-bill/finalise']);
  expect(sent[1].body).toEqual({ patientOnly: true, version: 2 });
  expect(sent[2].body).toEqual({ version: 3, payerShare: '4000.00' });
});
