// DEV-071 (EC-46) the pre-authorisation workflow in the browser: the checklist is ticked, the estimate goes, the payer
// approves less; the bill so far shows what the payer covers and the patient's share, warns when it passes the
// approval, and the enhancement goes from the same panel.
import { expect, test } from '@playwright/test';
import { expectAccessible } from './a11y';
import { fakeKeycloak, RECEPTION } from './fake-keycloak';

test.use({ serviceWorkers: 'block' });
type Json = Record<string, unknown>;
const BILLING = { ...RECEPTION, userId: 'bina', roles: ['billing'], permissions: ['PATIENT_READ', 'BILL_CREATE', 'PAYMENT_COLLECT', 'CLAIM_MANAGE'] };
const stay = { id: 's1', bedId: 'bed-R1', bedCode: 'R1', wardName: 'Male ward', bedClassName: 'General', dailyRate: '1500.00', startedAt: '2027-07-05T04:30:00Z' };
const admission = { id: 'a1', number: 'IP/2627/000009', patientId: 'p-9', patientName: 'Kamal Bhagat', patientMrn: 'SSH1/2627/000031', patientSex: 'MALE', patientAge: 58,
  doctorId: 'd1', doctorName: 'Dr. Asha Kale', reason: 'Fever', admittedAt: '2027-07-05T04:30:00Z', status: 'ADMITTED', version: 1, currentStay: stay, stays: [stay] };
const billBase = { admissionId: 'a1', admissionNumber: 'IP/2627/000009', patientId: 'p-9', patientName: 'Kamal Bhagat', wardName: 'Male ward', bedCode: 'R1',
  admittedAt: '2027-07-05T04:30:00Z', bedDays: 3, bedCharges: '4500.00', consumables: '0.00', total: '4500.00', held: '1000.00', left: '1000.00', toPay: '0.00',
  low: false, noDeposit: false, lowLevel: '500.00', asOf: '2027-07-07T03:00:00Z', deposits: [] };
const docs = (got: boolean): Json[] => [
  { id: 'k1', name: 'Pre-authorisation form signed by the treating doctor', required: true, received: got },
  { id: 'k2', name: 'Cost estimate', required: true, received: got },
  { id: 'k3', name: 'Investigation reports that support the diagnosis', required: false, received: false }];

test('papers ticked, estimate sent, approved for less; the bill shows both shares and the enhancement goes', async ({ page }) => {
  await fakeKeycloak(page, BILLING, 'Bina Bhagat');
  await page.route('**/api/bed-board*', (r) => r.fulfill({ json: { today: '2027-07-07', counts: { free: 0, occupied: 1, dischargeDue: 0, cleaning: 0, blocked: 0 }, wards: [] } }));
  await page.route(/\/api\/doctors(\?|$)/, (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions(\?.*)?$/, (r) => r.fulfill({ json: [admission] }));
  await page.route('**/api/ipd/low-deposits', (r) => r.fulfill({ json: [] }));
  await page.route('**/api/final-bills/waiting', (r) => r.fulfill({ json: [] }));
  await page.route(/\/api\/admissions\/a1\/family-links/, (r) => r.fulfill({ json: [] }));
  await page.route('**/api/payers', (r) => r.fulfill({ json: [{ id: 'py1', name: 'Star Health', kind: 'INSURER', active: true }] }));
  await page.route(/\/api\/patients\/p-9\/coverage/, (r) => r.fulfill({ json: [] }));
  let cover: Json | undefined;
  await page.route('**/api/admissions/a1/running-bill', (r) => r.fulfill({ json: { ...billBase, cover } }));
  let pa: Json = { id: 'pa1', admissionId: 'a1', payer: { id: 'py1', name: 'Star Health', kind: 'INSURER', active: true }, policyNumber: 'SH-1', approved: '0.00',
    decisions: [], createdAt: '2027-07-05T05:00:00Z', createdBy: 'Bina Bhagat', status: 'PREPARING', requests: [], documents: docs(false), missingRequired: 2 };
  const sent: { path: string; body: Json }[] = [];
  await page.route(/\/api\/admissions\/a1\/preauth(\/.*)?$/, (r) => {
    const path = new URL(r.request().url()).pathname.replace('/api/admissions/a1/preauth', '');
    if (r.request().method() === 'GET') return r.fulfill({ json: pa });
    const body = r.request().postDataJSON() as Json; sent.push({ path, body });
    if (path.startsWith('/documents/')) {
      const d = (pa.documents as Json[]).map((x) => x.id === path.split('/')[2] ? { ...x, received: body.received, receivedBy: 'Bina Bhagat' } : x);
      pa = { ...pa, documents: d, missingRequired: d.filter((x) => x.required && !x.received).length };
    }
    if (path === '/requests') {
      const reqs = [...(pa.requests as Json[]), { id: `r${sent.length}`, seq: (pa.requests as Json[]).length + 1, kind: (pa.requests as Json[]).length ? 'ENHANCEMENT' : 'INITIAL',
        requested: `${body.requestedRupees}.00`, submittedAt: '2027-07-06T05:00:00Z', submittedBy: 'Bina Bhagat', answered: false }];
      pa = { ...pa, requests: reqs, requested: `${body.requestedRupees}.00`, status: 'WAITING' };
      cover = { payerName: 'Star Health', status: 'WAITING', requested: pa.requested, approved: pa.approved, covered: pa.approved === '0.00' ? '0.00' : '3300.00',
        patientShare: pa.approved === '0.00' ? '4500.00' : '1200.00', nearLimit: false, overLimit: pa.approved !== '0.00' };
    }
    if (path === '/decisions') {
      pa = { ...pa, approved: `${body.approvedRupees}.00`, status: 'PARTLY_APPROVED', requests: (pa.requests as Json[]).map((x) => ({ ...x, answered: true })),
        decisions: [...(pa.decisions as Json[]), { id: 'd1', seq: 1, status: 'APPROVED', approved: `${body.approvedRupees}.00`, reference: body.reference, recordedAt: '2027-07-06T08:00:00Z', recordedBy: 'Bina Bhagat' }] };
      cover = { payerName: 'Star Health', status: 'PARTLY_APPROVED', requested: pa.requested, approved: '3300.00', covered: '3300.00', patientShare: '1200.00', nearLimit: false, overLimit: true };
    }
    return r.fulfill({ json: pa });
  });

  await page.goto('/inpatients');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByRole('button', { name: 'Bill so far for Kamal Bhagat' }).click();
  const panel = page.getByRole('region', { name: 'Pre-authorisation' });
  await expect(panel).toContainText('Papers being gathered');
  await expect(panel.getByRole('heading', { name: 'Papers (2 required still missing)' })).toBeVisible();
  await expect(panel).toContainText('Tick every required paper before the request goes to the payer.');
  await panel.getByRole('checkbox', { name: 'Pre-authorisation form signed by the treating doctor' }).click();
  await panel.getByRole('checkbox', { name: 'Cost estimate' }).click();
  await expect(panel.getByRole('heading', { name: 'Papers (0 required still missing)' })).toBeVisible();

  const req = panel.getByRole('form', { name: 'Send the request to the payer' });
  await req.getByLabel('Estimate in rupees').fill('6,000');
  await req.getByRole('button', { name: 'Send the request to the payer' }).click();
  await expect(panel.getByRole('status').first()).toContainText('The request is recorded as sent.');
  await expect(panel).toContainText('Waiting for the payer');

  const answer = panel.getByRole('form', { name: "Record the payer's answer" });
  await answer.getByLabel('Approved amount in rupees (the new total for an enhancement)').fill('3300');
  await answer.getByLabel("Payer's reference").fill('AL-1');
  await answer.getByRole('button', { name: "Record the payer's answer" }).click();
  await expect(panel).toContainText('Approved for less than asked');
  await expect(panel).toContainText('asked for ₹6000.00 · approved now ₹3300.00');

  // the bill so far (EC-46): what the payer covers and the patient's share, with the warning
  await page.reload();
  await page.getByRole('button', { name: 'Bill so far for Kamal Bhagat' }).click();
  const figures = page.getByRole('definition');
  await expect(page.getByText('Star Health covers so far')).toBeVisible();
  await expect(figures.filter({ hasText: '₹3300.00' }).first()).toBeVisible();
  await expect(figures.filter({ hasText: '₹1200.00' })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('The bill so far is above the ₹3300.00 approved: ask the payer for an enhancement');
  await expectAccessible(page, 'bill so far with cover');

  const more = page.getByRole('form', { name: 'Ask for an enhancement' });
  await more.getByLabel('New total to ask for, rupees').fill('8000');
  await more.getByRole('button', { name: 'Ask for an enhancement' }).click();
  await expect(page.getByRole('region', { name: 'Pre-authorisation' })).toContainText('Waiting for the payer');
  expect(sent.map((s) => s.path)).toEqual(['/documents/k1', '/documents/k2', '/requests', '/decisions', '/requests']);
  expect(sent[2].body).toEqual({ requestedRupees: '6000' });
  expect(sent[4].body).toEqual({ requestedRupees: '8000' });
});
